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
internal class FishVoiceCache(private val dir: File, private val maxBytes: Long = FishCachePolicy.MaxBytes, private val maxEntries: Int = FishCachePolicy.MaxEntries) {
    private companion object { val CacheName = Regex("[0-9a-f]{64}\\.mp3") }
    private fun entries() = dir.listFiles().orEmpty().filter { it.isFile && CacheName.matches(it.name) }
    fun contains(key: String): Boolean = FishCachePolicy.valid(File(dir, "$key.mp3"))
    fun readForStage(key: String): ByteArray? {
        val file=File(dir,"$key.mp3")
        if(!FishCachePolicy.valid(file) || file.length()>FmCachedStage.MaxBytes) return null
        return file.readBytes().takeIf { it.size in 4..FmCachedStage.MaxBytes }
    }
    fun hit(key: String, targetDir: File): File? {
        val file = File(dir, "$key.mp3")
        if (!FishCachePolicy.valid(file)) { file.delete(); return null }
        val copy = File.createTempFile("dj-api-", ".mp3", targetDir)
        return try {
            file.copyTo(copy, overwrite = true)
            file.setLastModified(System.currentTimeMillis())
            copy
        } catch (e: Exception) { copy.delete(); throw e }
    }
    fun put(key: String, clip: File) {
        if (!FishCachePolicy.valid(clip)) return
        dir.mkdirs()
        val temporary = File.createTempFile("pending-", ".tmp", dir)
        try {
            clip.copyTo(temporary, overwrite = true)
            val target = File(dir, "$key.mp3")
            if (!temporary.renameTo(target)) return
            target.setLastModified(System.currentTimeMillis())
        } finally { temporary.delete() }
        prune()
    }
    fun prune() {
        val snapshot = dir.listFiles().orEmpty()
        val files = ArrayList<File>()
        for (file in snapshot) {
            if (!file.isFile) continue
            if (file.name.startsWith("pending-")) file.delete()
            else if (CacheName.matches(file.name)) files.add(file)
        }
        FishCachePolicy.evictions(files.map { Triple(it.name, it.length(), it.lastModified()) }, maxBytes, maxEntries)
            .forEach { File(dir, it).delete() }
    }
    fun stats(): Pair<Int, Long> = entries().let { it.size to it.sumOf(File::length) }
    fun clear() { dir.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() } }
}

internal data class PreparedDjSpeech(val files: List<File>, val source: String)
