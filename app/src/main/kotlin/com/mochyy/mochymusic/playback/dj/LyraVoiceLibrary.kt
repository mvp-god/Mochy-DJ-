package com.mochyy.mochymusic.playback.dj

import java.io.File

/** Local bounded metadata, never guesses the contents of older hash-only MP3s. */
internal class LyraVoiceIndex(private val dir: File) {
    data class Entry(val key: String, val scope: String, val text: String)
    private val file = File(dir,"library-v2.tsv")
    private val entries = LinkedHashMap<String,Entry>()
    init {
        runCatching {
            if (file.isFile && file.length() <= 8_000_000L)
                file.useLines { lines -> lines.take(2048).forEach { line ->
                    val parts = line.split('\t',limit=3)
                    if (parts.size == 3 && validHash(parts[0]) && validHash(parts[1])) {
                        val text = runCatching { String(decode(parts[2]),Charsets.UTF_8) }.getOrNull()
                        if (text != null && text.length in 1..500) entries[parts[0]] = Entry(parts[0],parts[1],text)
                    }
                } }
        }
    }
    private val hex = "0123456789abcdef"
    private fun encode(bytes: ByteArray) = buildString(bytes.size * 2) {
        for (b in bytes) { val v = b.toInt() and 255; append(hex[v ushr 4]); append(hex[v and 15]) }
    }
    private fun decode(value: String): ByteArray {
        require(value.length <= 4000 && value.length % 2 == 0)
        return ByteArray(value.length / 2) { i ->
            val a = value[i*2].digitToInt(16)
            val b = value[i*2+1].digitToInt(16)
            ((a shl 4) or b).toByte()
        }
    }
    private fun validHash(v: String) = v.length == 64 && v.all { it in '0'..'9' || it in 'a'..'f' }
    fun matches(scope: String): List<Entry> = entries.values.toList().asReversed().filter { it.scope == scope }.take(16)
    fun remember(key: String, scope: String, text: String) {
        if (!validHash(key) || !validHash(scope) || text.isBlank() || text.length > 500) return
        if (entries[key] == Entry(key,scope,text)) return
        entries.remove(key); entries[key] = Entry(key,scope,text)
        while (entries.size > 2048) entries.remove(entries.keys.first())
        persist()
    }
    fun retain(valid: (String) -> Boolean) {
        if (entries.keys.removeAll { !valid(it) }) persist()
    }
    fun clear() { entries.clear(); file.delete() }
    private fun persist() {
        runCatching {
            dir.mkdirs()
            val temp = File.createTempFile("pending-library-", ".tmp",dir)
            try {
                temp.bufferedWriter().use { out ->
                    entries.values.forEach { e ->
                        out.append(e.key).append('\t').append(e.scope).append('\t')
                            .append(encode(e.text.toByteArray(Charsets.UTF_8))).append('\n')
                    }
                }
                temp.renameTo(file)
            } finally { temp.delete() }
        }
    }
}

internal object LyraVoiceLibrary {
    // Complete, original sentences; never mention an unverified artist, song, time or fact.
    fun generic(profile: String?): List<String> = when (profile) {
        "professional" -> listOf("Continuamos con nuestra selección musical.", "Es momento de escuchar la siguiente pista.")
        "charismatic" -> listOf("Seguimos disfrutando de buena música.", "Aquí tienes otra canción para tu sesión.")
        "humor" -> listOf("La buena música no se toma un descanso.", "Vamos con otra, que la música sigue.")
        "energy" -> listOf("¡Vamos con más música!", "Que siga el ritmo con esta canción.")
        "relax" -> listOf("Sin prisa, seguimos con más música.", "Vamos con otra canción para disfrutar.")
        else -> listOf("Continuamos con más música.", "Aquí tienes la siguiente canción.")
    }
    fun scope(model: String, voice: String, profile: String?, subject: String) =
        FishCachePolicy.key(model,voice,"library-v2|"+profile.orEmpty()+"|"+subject)
    fun songSubject(mediaId: String?, title: String, artist: String): String? =
        mediaId?.takeIf { it.isNotBlank() }?.let { "${it.length}:$it${title.length}:$title${artist.length}:$artist" }
    fun localAllowed(mode: String, enabled: Boolean, dynamic: Boolean): Boolean =
        mode == "offline" && enabled
    // Preserve artist names, accents, and multilingual spelling. Canonical Unicode
    // and whitespace avoid artificial pronunciation breaks and equivalent cache misses.
    fun normalizeSpeech(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
            .replace(Regex("[\\p{Cc}\\s]+"), " ").trim()
    fun candidates(original: String, alternatives: List<String>): List<String> =
        (listOf(original) + alternatives).filter { it.isNotBlank() && it.length <= 500 }.distinct().take(240)
}
