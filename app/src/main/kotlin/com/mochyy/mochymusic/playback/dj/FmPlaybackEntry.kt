package com.mochyy.mochymusic.playback.dj

/** Entry identity independent of queue index. Actual repeats and new entries
 * still receive a new key, while timeline-only edits do not. Main thread only. */
internal class FmPlaybackEntry {
    private var id: String? = null
    private var epoch = 0L
    fun transition(mediaId: String?, playlistOnly: Boolean) {
        if (mediaId != id || !playlistOnly) {
            id = mediaId
            epoch++
        }
    }
    fun key(mediaId: String?): String? {
        if (mediaId != id) transition(mediaId,true)
        return mediaId?.let { "$epoch:$it" }
    }
    companion object {
        fun shouldCancel(oldId: String?, newId: String?, explicitSeek: Boolean, autoTransition: Boolean): Boolean =
            explicitSeek || autoTransition || oldId != newId
    }
}
