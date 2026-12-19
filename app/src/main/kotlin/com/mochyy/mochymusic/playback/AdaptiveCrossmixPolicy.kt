package com.mochyy.mochymusic.playback

/** A fallback is only useful when a prepared deck can overlap audible media. */
internal object AdaptiveCrossmixPolicy {
    const val MaxMs = 5_000L
    const val MinMs = 1_000L
    fun remainingWallMs(durationMs: Long, positionMs: Long, speed: Float): Long {
        if (durationMs <= 0L || positionMs < 0L || positionMs >= durationMs ||
            !speed.isFinite() || speed <= 0f) return 0L
        return ((durationMs - positionMs) / speed.toDouble()).toLong()
    }
    fun duration(durationMs: Long, positionMs: Long, speed: Float): Long? =
        remainingWallMs(durationMs, positionMs, speed).coerceAtMost(MaxMs).takeIf { it >= MinMs }
}
