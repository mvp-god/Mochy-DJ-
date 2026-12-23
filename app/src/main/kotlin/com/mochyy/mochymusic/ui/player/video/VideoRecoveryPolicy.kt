package com.mochyy.mochymusic.ui.player.video

/** Small, deterministic limits shared by the video driver and the video session. */
internal object VideoRecoveryPolicy {
    const val MaxRefreshes = 3
    const val LookupTimeoutMs = 10_000L
    private const val FrameTimeoutMs = 15_000L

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
