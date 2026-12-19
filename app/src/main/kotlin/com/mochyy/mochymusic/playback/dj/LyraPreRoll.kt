package com.mochyy.mochymusic.playback.dj

/** Only a freshly registered Lyra queue can reserve the first sample. */
internal object LyraPreRoll {
    const val PREPARATION_LIMIT_MS = 12_000L

    fun allowed(registered: Boolean, play: Boolean, positionMs: Long, mode: String, safe: Boolean): Boolean =
        registered && play && positionMs == 0L && safe && mode in setOf("adaptive", "pause", "intro", "overlay")

    fun mayResume(requested: Boolean, sameEntry: Boolean, sameOutput: Boolean, paused: Boolean, safe: Boolean): Boolean =
        requested && sameEntry && sameOutput && paused && safe
}
