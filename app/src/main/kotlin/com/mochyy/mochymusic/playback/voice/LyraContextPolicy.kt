package com.mochyy.mochymusic.playback.voice

import java.text.Normalizer
import java.util.Locale

/** Lyra-only explicit genre checks. Unknown metadata is not proof of a match. */
internal object LyraContextPolicy {
    private fun key(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    fun genreQuery(value: String): String = key(value).removePrefix("un poco de ").removePrefix("musica de ").removePrefix("musica ").let {
        when (it) { "regueton" -> "reggaeton"; "chicha" -> "chicha peruana"; else -> it }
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
