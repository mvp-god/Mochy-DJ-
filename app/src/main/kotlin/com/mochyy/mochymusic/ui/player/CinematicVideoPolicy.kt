package com.mochyy.mochymusic.ui.player

import java.text.Normalizer
import java.util.Locale

internal object CinematicVideoPolicy {
    private val rejected = Regex("""\b(?:lyrics?|letra[s]?|karaoke|cover|nightcore|sped[ -]?up|slowed|remix|reaction|tutorial|live|en vivo|subtitulado|subtitulos)\b""")
    private val related = Regex("""\b(?:official visualizer|official visualiser|official performance video|official music video|official video|video oficial)\b""")
    fun key(raw: String): String = Normalizer.normalize(raw,Normalizer.Form.NFD)
        .replace(Regex("""\p{M}+"""),"").lowercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}]+""")," ").trim()

    // Metadata-only checks. A provider can mislabel a lyric video.
    fun rank(title: String, artists: List<String>, candidate: String, credits: List<String>, official: Boolean): Int? {
        val raw = key(candidate)
        if (rejected.containsMatchIn(raw)) return null
        val target = key(normalizeCanvasSongTitle(title))
        val actual = key(normalizeCanvasSongTitle(candidate))
            .replace(Regex("""\s+(?:official music video|official visualizer|official visualiser|official performance video|official video|video oficial)$"""),"").trim()
        if (target.isBlank()) return null
        val wanted = artists.map(::key).filter(String::isNotBlank).toSet()
        if (wanted.isEmpty() || credits.map(::key).none { it in wanted }) return null
        // Accept artist credits appended or prepended to the exact title, not arbitrary fuzzy words.
        val cleaned = actual.replace(Regex("""\s+(?:official music video|official video|video oficial|official visualizer)$"""), "").trim()
        val residual = when {
            cleaned == target -> ""
            cleaned.startsWith(target + " ") -> cleaned.removePrefix(target + " ")
            cleaned.endsWith(" " + target) -> cleaned.removeSuffix(" " + target)
            else -> return null
        }
        val creditWords = (wanted + credits.map(::key)).flatMap { it.split(" ") }.toSet() + setOf("ft","feat","featuring","con","y","x","with")
        if (residual.isNotBlank() && residual.split(" ").any { it !in creditWords }) return null
        return if (official) 2 else if (related.containsMatchIn(raw)) 1 else null
    }
}
