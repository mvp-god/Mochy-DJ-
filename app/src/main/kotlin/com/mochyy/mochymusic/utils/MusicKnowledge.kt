package com.mochyy.mochymusic.utils

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Original, factual Spanish templates. Never translate names or copy a provider's prose. */
internal object MusicKnowledge {
    private val es = Locale.forLanguageTag("es-PE")
    private val genres = mapOf(
        "pop" to "Pop", "rock" to "Rock", "latin" to "Música latina", "latin pop" to "Pop latino",
        "latin rock" to "Rock latino", "latin urban" to "Urbano latino", "urbano latino" to "Urbano latino",
        "reggaeton" to "Reguetón", "reggaetón" to "Reguetón", "regueton" to "Reguetón", "reguetón" to "Reguetón",
        "bachata" to "Bachata", "salsa" to "Salsa", "merengue" to "Merengue", "cumbia" to "Cumbia",
        "electronic" to "Electrónica", "electronic music" to "Música electrónica",
        "dance" to "Música de baile", "dance pop" to "Pop bailable", "hip hop" to "Hip hop",
        "hip-hop" to "Hip hop", "rap" to "Rap", "r&b" to "R&B", "r&b/soul" to "R&B y soul",
        "soul" to "Soul", "jazz" to "Jazz", "blues" to "Blues", "classical" to "Música clásica",
        "classical music" to "Música clásica", "country" to "Country", "folk" to "Folk",
        "alternative" to "Alternativa", "alternative rock" to "Rock alternativo",
        "indie pop" to "Pop independiente", "indie rock" to "Rock independiente",
        "hard rock" to "Hard rock", "heavy metal" to "Heavy metal", "metal" to "Metal",
        "punk rock" to "Punk rock", "soundtrack" to "Banda sonora", "instrumental" to "Instrumental",
        "christian" to "Música cristiana", "gospel" to "Góspel", "world music" to "Músicas del mundo"
    )

    fun clean(raw: String?, max: Int = 150): String? {
        val value = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        return value.takeIf { it.isNotBlank() && it.length <= max && !it.contains("://") &&
            !it.contains('<') && !it.contains('>') && !it.contains('{') && !it.contains('}') &&
            it.none(Char::isISOControl) }
    }

    fun genre(raw: String?): String? = clean(raw, 80)?.let { value ->
        genres[value.lowercase(Locale.ROOT)] ?: value
    }

    fun genreList(values: List<String>?): String? = values.orEmpty().mapNotNull(::genre)
        .distinctBy { it.lowercase(Locale.ROOT) }.take(3).joinToString(", ").ifBlank { null }

    fun date(raw: String?): String? {
        val iso = raw?.trim() ?: return null
        val year = iso.take(4).toIntOrNull()?.takeIf { it in 1000..2099 } ?: return null
        return when (iso.length) {
            10 -> runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d 'de' MMMM 'de' uuuu",es)) }.getOrNull()
            7 -> runCatching { YearMonth.parse(iso).format(DateTimeFormatter.ofPattern("MMMM 'de' uuuu",es)) }.getOrNull()
            4 -> year.toString()
            else -> null
        }
    }

    fun summary(album: String?, releaseDate: String?, genres: List<String>?, writers: List<String>?,
                producers: List<String>?, label: String?): String? {
        fun names(values: List<String>?) = values.orEmpty().mapNotNull { clean(it,80) }.distinct()
            .take(3).joinToString(", ").ifBlank { null }
        return listOfNotNull(
            clean(album)?.let { "Álbum: $it." },
            date(releaseDate)?.let { "Lanzamiento: $it." },
            genreList(genres)?.let { "Género: $it." },
            names(writers)?.let { "Composición: $it." },
            names(producers)?.let { "Producción: $it." },
            clean(label)?.let { "Sello discográfico: $it." }
        ).joinToString("\n").ifBlank { null }
    }
}

/** Bounded, synchronized, expiring in-memory cache; no network or disk on access. */
internal class BoundedKnowledgeCache<K, V>(private val limit: Int, private val ttlMs: Long) {
    private data class Entry<V>(val value: V, val at: Long)
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    init { require(limit > 0 && ttlMs > 0) }
    @Synchronized fun get(key: K, now: Long): V? {
        val entry = entries[key] ?: return null
        if (now - entry.at !in 0 until ttlMs) { entries.remove(key); return null }
        return entry.value
    }
    @Synchronized fun put(key: K, value: V, now: Long) {
        entries[key] = Entry(value, now)
        while (entries.size > limit) entries.remove(entries.keys.first())
    }
    @Synchronized fun clear() = entries.clear()
    @Synchronized fun size() = entries.size
}
