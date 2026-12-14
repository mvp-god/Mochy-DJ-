package com.mochyy.mochymusic.playback.dj

/** Monotonic progress of a local announcement, including transitions between cached clips. */
internal class FmSpeechProgress(start: Long, private val stallMs: Long = 3_000L) {
    private var lastProgressAt = start
    private var lastIndex = -1
    private var lastPosition = 0L

    fun observe(now: Long, index: Int, position: Long, playing: Boolean): Boolean {
        if (!playing || index < 0 || position < 0L) return false
        val advanced = if (lastIndex == -1) position > 0L
            else index > lastIndex || (index == lastIndex && position > lastPosition)
        if (advanced) lastProgressAt = now
        lastIndex = index
        lastPosition = position
        return advanced
    }

    fun stalled(now: Long): Boolean = now - lastProgressAt >= stallMs
}
