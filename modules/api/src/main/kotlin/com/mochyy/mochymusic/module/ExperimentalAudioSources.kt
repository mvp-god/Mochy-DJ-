package com.mochyy.mochymusic.module

/** Explicit, playback-only public catalog sources. No synthetic IDs may fall through to YouTube. */
object ExperimentalAudioSources {
    const val Jamendo = "jamendo"
    const val Audius = "audius"
    private val supported = setOf(Jamendo, Audius)
    private val jamendoId = Regex("[1-9][0-9]{0,18}")
    private val audiusId = Regex("[A-Za-z0-9]{1,32}")

    fun isSource(id: String): Boolean = id in supported

    fun sourceOfMediaId(id: String): String? = supported.firstOrNull { id.startsWith("svc:$it:") }

    // Recognize even malformed provider-prefixed IDs so they cannot fall through to other routes.
    fun isMediaId(id: String): Boolean = sourceOfMediaId(id) != null

    fun validTrackId(source: String, trackId: String?): Boolean = trackId != null && when (source) {
        Jamendo -> jamendoId.matches(trackId)
        Audius -> audiusId.matches(trackId)
        else -> false
    }

    fun trackId(source: String, mediaId: String): String? =
        mediaId.takeIf { isSource(source) && it.startsWith("svc:$source:") }
            ?.removePrefix("svc:$source:")?.takeIf { validTrackId(source, it) }

    fun isStreamCacheKey(key: String?): Boolean =
        key != null && supported.any { key.startsWith("module|$it|") }
}
