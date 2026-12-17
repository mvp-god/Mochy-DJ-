package com.mochyy.mochymusic.playback.voice

import java.text.Normalizer
import java.util.Locale

/** Lyra-only explicit genre checks. Unknown metadata is not proof of a match. */
internal object LyraContextPolicy {
    private fun key(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    fun genreQuery(value: String): String = key(value).removePrefix("un poco de ").removePrefix("musica de ").removePrefix("musica ").let {
        when (it) { "regueton" -> "reggaeton"; "chicha" -> "chicha peruana"; "electronic", "edm" -> "electronica"; "rap" -> "hip hop"; else -> it }
    }
    // A related artist is allowed only when the seed recordings agree on a
    // unique recognized genre. Ties and missing metadata never loosen context.
    fun dominantGenre(recordings: List<List<String>>): String? {
        val known = LyraCommands.genres.map(::genreQuery).toSet()
        val votes = recordings.flatMap { tags -> tags.map(::genreQuery).filter { it in known }.distinct() }
            .groupingBy { it }.eachCount()
        val max = votes.values.maxOrNull() ?: return null
        return votes.filterValues { it == max }.keys.singleOrNull()
    }
    fun matchesGenre(request: String, tags: List<String>): Boolean {
        val genre = genreQuery(request)
        if (genre.isBlank()) return false
        val aliases = when (genre) {
            "chicha peruana" -> setOf("chicha", "chicha peruana")
            "reggaeton" -> setOf("reggaeton", "regueton")
            "electronica" -> setOf("electronica", "electronic", "edm")
            "hip hop" -> setOf("hip hop", "rap")
            else -> setOf(genre)
        }
        return tags.any { key(it) in aliases }
    }
}
