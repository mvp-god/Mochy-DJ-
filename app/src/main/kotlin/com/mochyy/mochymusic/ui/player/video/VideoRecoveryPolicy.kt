package com.mochyy.mochymusic.ui.player.video

/** Small, deterministic limits shared by the video driver and the video session. */
internal object VideoRecoveryPolicy {
    const val MaxRefreshes = 3
    const val LookupTimeoutMs = 10_000L
    private const val FrameTimeoutMs = 15_000L

    // The separate muted video player must not claim the full Media3 default video budget.
    const val VideoBufferBytes = 24 * 1024 * 1024
    const val VideoMinBufferMs = 8_000
    const val VideoMaxBufferMs = 24_000

    fun backgroundAutoCap(constrained: Boolean): Int = if (constrained) 480 else 720

    // A sustained drop batch counts; isolated drops and a release-induced giant time
    // interval do not trigger a quality switch. Existing decoder fallback is monotonic.
    fun shouldStepDown(drops: Int, elapsedMs: Long): Boolean =
        elapsedMs in 1_000L..10_000L && drops >= 18 && drops * 1_000L >= elapsedMs * 2L

    // Explicit/healthy same-source reattachments resume without a transport rebuild.
    fun needsReload(retry: Boolean, changed: Boolean, reusable: Boolean, newAttempt: Boolean, ready: Boolean): Boolean =
        retry || changed || !reusable || (newAttempt && !ready)


    fun exhausted(failures: Int): Boolean = failures > MaxRefreshes
    fun retryBackoffMs(failures: Int): Long = 1_000L * failures * failures

    // Every refresh gets its own resolver and first-frame window, not the original load's timer.
    fun recoveryWaitMs(failures: Int): Long =
        if (failures == 0) FrameTimeoutMs
        else retryBackoffMs(failures) + LookupTimeoutMs + FrameTimeoutMs

    fun shouldRecover(expectsFrame: Boolean, hasFrame: Boolean, stalled: Boolean): Boolean =
        expectsFrame && (!hasFrame || stalled)
    private const val EndToleranceMs = 250L

    fun clamp(positionMs: Long, durationMs: Long): Long =
        if (durationMs <= 0L) positionMs.coerceAtLeast(0L)
        else positionMs.coerceIn(0L, durationMs - 1L)

    fun synchronizedTarget(songMs: Long, durationMs: Long, positionAt: ((Long) -> Long)?): Long? =
        positionAt?.invoke(songMs)?.let { synchronizedLoopTarget(it, durationMs) }
            ?: if (durationMs > 0L) songMs.coerceAtLeast(0L) % durationMs else null

    // Preserve a negative mapped intro hold, but loop rather than stalling at an exhausted outro.
    fun synchronizedLoopTarget(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L && positionMs >= durationMs) positionMs % durationMs else positionMs

    // Independent video repeats by its own duration, including a refreshed link at its old end.
    fun independentStart(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L) positionMs.coerceAtLeast(0L) % durationMs else positionMs.coerceAtLeast(0L)

    fun restartEnded(targetMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && targetMs < (durationMs - EndToleranceMs).coerceAtLeast(1L)

    fun nextFailure(current: Int): Int = (current + 1).coerceAtMost(MaxRefreshes + 1)
}
