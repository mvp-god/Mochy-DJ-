package com.mochyy.mochymusic.playback.dj

/** Distinguish actual overlap from the tempo recovery tail of Crossmix.
 * Preparation is silent: only the current incoming entry may prepare during a transition.
 */
internal object FmTransitionPolicy {
    fun blocks(armed: Boolean, outgoingStillActive: Boolean): Boolean =
        armed || outgoingStillActive

    // Strict intro is the only mode which must stop at the lyric boundary.
    // Adaptive speech keeps the existing ducking and handoff/transport guards.
    fun stopsAtIntroEnd(mode: String): Boolean = mode == "intro"

    fun canPrepare(transition: Boolean, incomingKey: String?, currentKey: String?): Boolean =
        transition && incomingKey != null && incomingKey == currentKey
}
