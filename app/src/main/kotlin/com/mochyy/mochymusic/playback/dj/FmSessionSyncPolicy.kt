package com.mochyy.mochymusic.playback.dj

/**
 * Objective B2 & B3: Lyra anticipatory synthesis continuity and real session-boundary
 * detection.
 *
 * - Brief pauses (< 15 min on the same day) remain silent — no "Reanudamos la música"
 *   after a short pause.
 * - Normal Play always starts immediately; background greeting/song intro speaks in
 *   the first safe window.
 * - Confirmed next-entry Fish synthesis is preserved across natural track promotion
 *   instead of being cancelled prematurely.
 */
internal object FmSessionSyncPolicy {
    const val RealSessionIdleMs = 15 * 60_000L
    const val FishServiceMarginMs = 12_000L

    /**
     * Brief pauses are silent. A contextual return announcement is eligible only
     * after a genuine long idle, a calendar day change, or idle task removal.
     */
    fun shouldTriggerResumeReply(
        pauseDurationMs: Long,
        sameEntry: Boolean,
        crossDay: Boolean,
        taskRemovedWhileIdle: Boolean,
    ): Boolean {
        if (!sameEntry) return false
        if (taskRemovedWhileIdle || crossDay) return true
        return pauseDurationMs >= RealSessionIdleMs
    }

    /**
     * Preserves an already-staged or in-flight next-song Fish synthesis across
     * natural CrossMix / queue promotion when the incoming track matches the
     * confirmed reservation.
     */
    fun shouldPreserveStagedSynthesis(
        discardReplies: Boolean,
        incomingMediaId: String?,
        reservedMediaId: String?,
    ): Boolean = !discardReplies && !incomingMediaId.isNullOrBlank() && incomingMediaId == reservedMediaId

    /**
     * Normal Play is always immediate (never waits for Fish before starting audio).
     * Interactive "Sorpréndeme" / explicit voice requests keep their spoken opening.
     */
    fun shouldDelayPlayForOpening(isInteractiveRequest: Boolean): Boolean = isInteractiveRequest
}
