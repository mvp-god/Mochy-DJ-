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

/**
 * One director promotion, identified by playback entry (including repeats) and
 * transport epoch. A preparation window is not permission to play the voice.
 * The start deadline runs from audible release, independent of seek position.
 */
internal class FmPerformanceHandoff {
    private var entry: String? = null
    private var transport = 0L
    private var promotedAt = 0L
    private var releasedAt: Long? = null

    fun begin(key: String?, epoch: Long, now: Long) {
        entry = key?.takeIf { it.isNotBlank() }
        transport = epoch
        promotedAt = now
        releasedAt = null
    }

    private fun matches(key: String?, epoch: Long) =
        entry != null && key == entry && transport == epoch

    fun release(key: String?, epoch: Long, now: Long) {
        if (matches(key, epoch) && releasedAt == null && now >= promotedAt) releasedAt = now
    }

    fun inWindow(key: String?, epoch: Long, now: Long, preparing: Boolean): Boolean {
        if (!matches(key, epoch)) return false
        val release = releasedAt ?: return preparing && now - promotedAt in 0L..25_000L
        return now - release in 0L..12_000L
    }

    fun clear() { entry = null }
}
