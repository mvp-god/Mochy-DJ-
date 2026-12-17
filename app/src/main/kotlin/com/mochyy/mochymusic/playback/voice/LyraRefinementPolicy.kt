package com.mochyy.mochymusic.playback.voice

import java.text.Normalizer
import java.util.Locale

/** Refinement never broadens an established queue. Missing mood tags are not evidence. */
internal object LyraRefinementPolicy {
    private fun key(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    fun parse(raw: String): String? {
        val t = key(raw)
        if (!Regex("\\b(?:mas|more)\\b").containsMatchIn(t)) return null
        return when {
            Regex("\\b(?:romantica[s]?|romantico[s]?|romantic)\\b").containsMatchIn(t) -> "romantic"
            Regex("\\b(?:tranquila[s]?|tranquilo[s]?|relajante[s]?|relaxed|calm)\\b").containsMatchIn(t) -> "calm"
            Regex("\\b(?:animada[s]?|animado[s]?|energetica[s]?|energetico[s]?|upbeat)\\b").containsMatchIn(t) -> "upbeat"
            Regex("\\b(?:antigua[s]?|antiguo[s]?|clasica[s]?|clasico[s]?|older)\\b").containsMatchIn(t) -> "older"
            else -> null
        }
    }
    fun matches(refinement: String, tags: List<String>): Boolean {
        val values = when (refinement) {
            "romantic" -> setOf("romantica", "romantico", "romantic", "love songs")
            "calm" -> setOf("tranquila", "tranquilo", "relax", "relajante", "calm", "chill")
            "upbeat" -> setOf("animada", "animado", "energetica", "energetico", "upbeat", "energetic")
            "older" -> setOf("oldies", "clasicos", "classic", "retro")
            else -> return false
        }
        return tags.any { tag -> val n = key(tag); n in values || n.split(" ").any { it in values } }
    }
}
