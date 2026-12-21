package com.mochyy.mochymusic.ui.player.video

/** Small, deterministic limits shared by the video driver and the video session. */
internal object VideoRecoveryPolicy {
    const val MaxRefreshes = 3
    private const val EndToleranceMs = 250L

    fun clamp(positionMs: Long, durationMs: Long): Long =
        if (durationMs <= 0L) positionMs.coerceAtLeast(0L)
        else positionMs.coerceIn(0L, durationMs - 1L)

    fun synchronizedTarget(songMs: Long, durationMs: Long, positionAt: ((Long) -> Long)?): Long? =
        positionAt?.invoke(songMs) ?: if (durationMs > 0L) songMs.coerceAtLeast(0L) % durationMs else null

    // Independent video repeats by its own duration, including a refreshed link at its old end.
    fun independentStart(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L) positionMs.coerceAtLeast(0L) % durationMs else positionMs.coerceAtLeast(0L)

    fun restartEnded(targetMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && targetMs < (durationMs - EndToleranceMs).coerceAtLeast(1L)

    fun nextFailure(current: Int): Int = (current + 1).coerceAtMost(MaxRefreshes + 1)
}
