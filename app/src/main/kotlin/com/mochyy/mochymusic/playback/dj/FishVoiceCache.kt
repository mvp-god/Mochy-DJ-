package com.mochyy.mochymusic.playback.dj

import java.io.File
import java.security.MessageDigest

/** Exact text/model/voice key, compatible with existing Fish prefix audio. */
internal object FishCachePolicy {
    const val MaxBytes = 200L * 1024 * 1024
    const val MaxClip = 8L * 1024 * 1024
    const val MaxEntries = 3200
    private const val Hex = "0123456789abcdef"
    fun key(model: String, voice: String, text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("fish|" + model + "|" + voice + "|" + text).toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 255
                append(Hex[value ushr 4])
                append(Hex[value and 15])
            }
        }
    }
    fun valid(file: File): Boolean = try {
        if (!file.isFile || file.length() !in 4L..MaxClip) false else file.inputStream().use {
            val a = it.read(); val b = it.read(); val c = it.read()
            (a == 73 && b == 68 && c == 51 && file.length() > 10L) ||
                (a == 255 && (b and 224) == 224 && (b and 24) != 8 && (b and 6) != 0 && (c and 240) != 240)
        }
    } catch (_: Exception) { false }
    fun retryMs(status: Int, retryAfter: String?, now: Long): Long {
        val server = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0L }?.coerceAtMost(604800L)?.times(1000)
            ?: runCatching {
                java.time.ZonedDateTime.parse(retryAfter.orEmpty(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli().minus(now).coerceIn(0L, 604800000L)
            }.getOrNull()
        val fallback = when (status) {
            429 -> 60_000L
            401, 403, 402 -> 300_000L
            else -> 30_000L
        }
        return maxOf(fallback, server ?: 0L)
    }
    fun evictions(entries: List<Triple<String, Long, Long>>, maxBytes: Long = MaxBytes, maxEntries: Int = MaxEntries): List<String> {
        var bytes = entries.sumOf { it.second }; var count = entries.size
        if (bytes <= maxBytes && count <= maxEntries) return emptyList()
        val result = mutableListOf<String>()
        for (entry in entries.sortedWith(compareBy<Triple<String, Long, Long>> { it.third }.thenBy { it.first })) {
            if (bytes <= maxBytes && count <= maxEntries) break
            result += entry.first; bytes -= entry.second; count--
        }
        return result
    }
    fun cloudAllowed(offline: Boolean, now: Long, retryAt: Long) = !offline && now >= retryAt
    fun parts(full: String, prefix: String?, detail: String?): List<String> =
        if (!prefix.isNullOrBlank() && !detail.isNullOrBlank()) listOf(prefix, detail) else listOf(full)
}

/** Accessed under DjVoice's coroutine mutex. Playback always gets an independent temporary copy. */
internal class FishVoiceCache(private val dir: File, private var maxBytes: Long = FishCachePolicy.MaxBytes, private var maxEntries: Int = FishCachePolicy.MaxEntries) {
    private companion object { val CacheName = Regex("[0-9a-f]{64}\\.mp3") }
    private data class Entry(val size: Long, val touched: Long)
    private val index = LinkedHashMap<String, Entry>()
    private val library = LyraVoiceIndex(dir)
    private var bytes = 0L
    init { rescan() }
    private fun remove(name: String) { index.remove(name)?.let { bytes -= it.size } }
    private fun record(file: File) {
        remove(file.name)
        val size = file.length()
        index[file.name] = Entry(size, file.lastModified())
        bytes += size
    }
    /** A single startup scan; explicit diagnostics can reconcile external disk changes. */
    fun rescan() {
        index.clear(); bytes = 0
        dir.listFiles().orEmpty().forEach { file ->
            if (file.isFile && file.name.startsWith("pending-")) file.delete()
            else if (file.isFile && CacheName.matches(file.name)) record(file)
        }
    }
    fun updateLimits(bytes: Long, count: Int) {
        maxBytes = bytes.coerceAtLeast(0L)
        maxEntries = count.coerceAtLeast(0)
        prune()
    }
    private fun verified(key: String): File? {
        val name = "$key.mp3"
        if (!CacheName.matches(name) || name !in index) return null
        val file = File(dir, name)
        if (!FishCachePolicy.valid(file)) {
            if (file.delete() || !file.exists()) remove(name)
            return null
        }
        return file
    }
    fun invalidate(key: String) {
        val name = "$key.mp3"
        if (!CacheName.matches(name)) return
        val file = File(dir, name)
        if (file.delete() || !file.exists()) remove(name)
        library.retain { "$it.mp3" in index }; identities.retain { "$it.mp3" in index }
    }
    fun contains(key: String): Boolean = verified(key) != null
    fun readForStage(key: String): ByteArray? {
        val file = verified(key) ?: return null
        if (file.length() > FmCachedStage.MaxBytes) return null
        return file.readBytes().takeIf { it.size in 4..FmCachedStage.MaxBytes }
    }
    fun hit(key: String, targetDir: File): File? {
        val file = verified(key) ?: return null
        val copy = File.createTempFile("dj-api-", ".mp3", targetDir)
        return try {
            file.copyTo(copy, overwrite = true)
            file.setLastModified(System.currentTimeMillis())
            record(file)
            copy
        } catch (e: Exception) { copy.delete(); throw e }
    }
    fun put(key: String, clip: File) {
        if (!CacheName.matches("$key.mp3") || !FishCachePolicy.valid(clip)) return
        dir.mkdirs()
        val temporary = File.createTempFile("pending-", ".tmp", dir)
        try {
            clip.copyTo(temporary, overwrite = true)
            val target = File(dir, "$key.mp3")
            if (!temporary.renameTo(target)) return
            target.setLastModified(System.currentTimeMillis())
            record(target)
        } finally { temporary.delete() }
        prune()
    }
    fun prune() {
        if (bytes <= maxBytes && index.size <= maxEntries) return
        val evict = FishCachePolicy.evictions(index.map { (name, e) -> Triple(name, e.size, e.touched) }, maxBytes, maxEntries)
        evict.forEach { name ->
            val file = File(dir, name)
            if (file.delete() || !file.exists()) remove(name)
        }
        library.retain { "$it.mp3" in index }; identities.retain { "$it.mp3" in index }
    }
    fun rememberVoice(key: String, scope: String?, text: String) {
        if (scope != null && "$key.mp3" in index) library.remember(key,scope,text)
    }
    fun compatible(scope: String): List<LyraVoiceIndex.Entry> = library.matches(scope).filter { "${it.key}.mp3" in index }
    private fun identityScope(model: String, voice: String) = FishCachePolicy.key(model, voice, "preview-identity-v1")
    fun rememberIdentity(key: String, model: String, voice: String) {
        // A separate synthetic metadata key would not point to the actual MP3;
        // keep the original subject index intact by maintaining a bounded sidecar.
        // The key below is the exact model/voice/text hash, validated by the index.
        identities.remember(key, identityScope(model, voice), "Fish")
    }
    private val identities = LyraVoiceIndex(File(dir, "identity").also { it.mkdirs() })
    fun previewKeys(model: String, voice: String): List<String> =
        identities.matches(identityScope(model, voice)).filter { "${it.key}.mp3" in index }.take(8).map { it.key }
    fun stats(): Pair<Int, Long> = index.size to bytes
    fun clear() {
        dir.listFiles().orEmpty().filter { it.isFile && (CacheName.matches(it.name) || it.name.startsWith("pending-")) }.forEach { it.delete() }
        library.clear()
        identities.clear()
        rescan()
    }
}

internal data class PreparedDjSpeech(val files: List<File>, val source: String, val cacheKeys: Set<String> = emptySet(), val spokenText: String? = null, val progressiveStream: ProgressiveFishStream? = null, val dispatchToken: Long = 0L, val dispatchTokens: Map<File, Long> = emptyMap())
