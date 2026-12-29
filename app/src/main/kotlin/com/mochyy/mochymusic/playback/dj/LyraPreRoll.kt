package com.mochyy.mochymusic.playback.dj

/** Explicit Lyra requests and genuine new listening sessions can reserve the first sample. */
internal object LyraPreRoll {
    // Interactive preparation has no artificial deadline; transport/provider work remains bounded.

    fun allowed(registered: Boolean, play: Boolean, positionMs: Long, mode: String, safe: Boolean): Boolean =
        registered && play && positionMs == 0L && safe && mode in setOf("adaptive", "pause", "intro", "overlay")

    fun ordinaryWelcome(firstArrival: Boolean, newSession: Boolean, greetingEnabled: Boolean,
                        play: Boolean, positionMs: Long, safe: Boolean): Boolean =
        (firstArrival || newSession) && greetingEnabled && play && positionMs == 0L && safe

    fun mayResume(requested: Boolean, sameEntry: Boolean, sameOutput: Boolean, paused: Boolean, safe: Boolean): Boolean =
        requested && sameEntry && sameOutput && paused && safe
}
