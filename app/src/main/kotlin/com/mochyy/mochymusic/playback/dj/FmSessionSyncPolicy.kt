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
    const val ExplicitUserResumeMinMs = 1_500L
    const val FishServiceMarginMs = 12_000L
    const val FishMinStageTimeoutMs = 25_000L
    const val FishMaxStageTimeoutMs = 35_000L
    const val FishProgressiveReadyTimeoutMs = 28_000L
    const val FishNormalReadTimeoutSec = 28L
    const val FishNormalCallTimeoutSec = 40L
    const val FishOptionalReadTimeoutSec = 30L
    const val FishOptionalCallTimeoutSec = 36L

    /**
     * Non-explicit pauses (< 15 min on the same day) remain silent.
     * Explicit user pauses (>= 1.5 s), genuine long idle (>= 15 min), calendar day changes,
     * or idle task removal trigger a contextual return announcement (P05-A04).
     */
    fun shouldTriggerResumeReply(
        pauseDurationMs: Long,
        sameEntry: Boolean,
        crossDay: Boolean,
        taskRemovedWhileIdle: Boolean,
        explicitUserPause: Boolean = false,
    ): Boolean {
        if (!sameEntry) return false
        if (taskRemovedWhileIdle || crossDay) return true
        if (explicitUserPause) return pauseDurationMs >= ExplicitUserResumeMinMs
        return pauseDurationMs >= RealSessionIdleMs
    }

    /**
     * Bounded percentile latency budget for Fish Audio pre-staging (P05-A02).
     * Adapts from observed TTFirstByte samples (e.g. 5s / 14s / 25s) within [25s, 35s].
     */
    fun adaptiveLatencyBudgetMs(recentFirstByteMs: List<Long>): Long {
        val valid = recentFirstByteMs.filter { it in 100L..60_000L }.sorted()
        if (valid.isEmpty()) return FishMinStageTimeoutMs
        val p85 = valid[((valid.size - 1) * 85) / 100]
        return (p85 + 10_000L).coerceIn(FishMinStageTimeoutMs, FishMaxStageTimeoutMs)
    }

    /**
     * Unified cloud pre-stage gate (P05-A01/A02): aligns RadioDj's 12s normal-mode runway
     * and priority LIGHT-thermal allowance with DjVoice.stageUpcoming.
     */
    fun mayStageCloudSong(
        mode: String,
        remainingMs: Long,
        priorityBudgetAllowed: Boolean,
        unmetered: Boolean,
        minWindowMs: Long = FishServiceMarginMs,
        maxWindowMs: Long = 65_000L,
    ): Boolean = mode == "auto" && priorityBudgetAllowed && unmetered && remainingMs in minWindowMs..maxWindowMs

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
