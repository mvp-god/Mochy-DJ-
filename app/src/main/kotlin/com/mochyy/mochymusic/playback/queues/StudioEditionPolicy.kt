package com.mochyy.mochymusic.playback.queues

/** Catalog evidence, not guesses based on an album name or a renamed video. */
internal enum class StudioEditionMode(val id: String) {
    NATIVE("native"), PREFERRED("preferred"), STRICT("strict");
    companion object {
        fun from(value: String?): StudioEditionMode = entries.firstOrNull { it.id == value } ?: STRICT
    }
}

internal object StudioEditionPolicy {
    private val videoSuffix = Regex("(?i)\\s*(?:[\\[(](?:official (?:music )?video|music video|video oficial|videoclip oficial|official video clip)[\\])]|(?:[-–—]\\s*|\\s+)(?:official (?:music )?video|video oficial|videoclip oficial|official video clip))\\s*$")
    private val nonStudio = Regex("(?i)(?:[\\[(]|[-–—]\\s*)(?:live(?: at| from| in)?\\b|en vivo\\b|en directo\\b|karaoke\\b|cover\\b|tributo\\b|tribute\\b)")
    fun cleanTitle(title: String): String = videoSuffix.replace(title, "").trim()
    fun videoMarker(title: String): Boolean = videoSuffix.containsMatchIn(title)
    fun verifiedAudio(type: String?, title: String): Boolean =
        type == "MUSIC_VIDEO_TYPE_ATV" && !videoMarker(title) && !nonStudio.containsMatchIn(title)
    fun shouldResolve(mode: StudioEditionMode, type: String?, title: String): Boolean = when (mode) {
        StudioEditionMode.NATIVE -> false
        StudioEditionMode.PREFERRED -> videoMarker(title) || (type != null && type != "MUSIC_VIDEO_TYPE_ATV")
        StudioEditionMode.STRICT -> !verifiedAudio(type, title) && !nonStudio.containsMatchIn(title)
    }
    fun mayKeepOriginal(mode: StudioEditionMode, type: String?, title: String): Boolean =
        mode != StudioEditionMode.STRICT || verifiedAudio(type, title)
}
