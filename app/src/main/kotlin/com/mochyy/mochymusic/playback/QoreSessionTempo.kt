package com.mochyy.mochymusic.playback

/** Pure session tempo policy. Match ratios are media-relative, expressive peak is absolute. */
internal object QoreSessionTempo {
    /** Hard ceiling of the optional DJ tempo boost (3.5.9). Never 1.60x. */
    const val BoostCeiling = 1.06f
    const val BoostBase = 1.05f

    /** DJ tempo selector. OFF (default) keeps both decks at exactly 1.00x; ON caps every speed at [BoostCeiling]. */
    @Volatile var boost: Boolean = false

    val Base: Float get() = if (boost) BoostBase else 1f
    val Max: Float get() = if (boost) BoostCeiling else 1f

    /** Absolute deck speed, also for user-crafted DJ Mix It ratios. OFF => exactly 1.00x. */
    fun absolute(speed: Float): Float {
        if (!boost) return 1f
        return speed.takeIf { it.isFinite() && it > 0f }?.coerceIn(.25f, BoostCeiling) ?: BoostBase
    }

    fun custom(ratio: Float): Float = absolute(Base * ratio)

    data class PairSpeed(val outgoing: Float, val incoming: Float)
    fun matched(outRatio: Float, inRatio: Float, factor: Float = 1f, targetPeak: Float = 1f): PairSpeed {
        if (!boost) return PairSpeed(1f, 1f)
        val safeOut = outRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        val safeIn = inRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        val high = maxOf(safeOut, safeIn)
        val start = minOf(Base, Max / high)
        val peak = targetPeak.takeIf { it.isFinite() }?.coerceIn(1f, Max) ?: 1f
        val progress = if (peak > 1f && factor.isFinite()) ((factor - 1f) / (peak - 1f)).coerceIn(0f, 1f) else 0f
        val end = maxOf(start, peak / high).coerceAtMost(Max / high)
        val scale = start + (end - start) * progress
        return PairSpeed(minOf(Max, safeOut * scale), minOf(Max, safeIn * scale))
    }
    fun eligiblePhrase(positionMs: Long, durationMs: Long, anchorMs: Long, beatMs: Float, pulses: Int, boundaryMs: Long?): Boolean {
        if (!beatMs.isFinite() || beatMs !in 200f..1500f || pulses !in 32..64 || anchorMs < positionMs) return false
        val end = anchorMs + beatMs * pulses
        return end + 1_000 <= durationMs && (boundaryMs == null || end + 1_000 <= boundaryMs)
    }

    /** Flexible phrase eligibility for DJ QORE accompaniment (supports 8/16/32/64-pulse segments). */
    fun eligibleSessionPhrase(
        positionMs: Long,
        durationMs: Long,
        anchorMs: Long,
        beatMs: Float,
        pulses: Int,
        boundaryMs: Long?,
        minPulses: Int = 8,
    ): Boolean {
        val lo = minPulses.coerceIn(4, 64)
        if (!beatMs.isFinite() || beatMs !in 200f..1500f || pulses !in lo..64 || anchorMs < positionMs) return false
        val end = anchorMs + beatMs * pulses
        return end + 1_000 <= durationMs && (boundaryMs == null || end + 1_000 <= boundaryMs)
    }
}
