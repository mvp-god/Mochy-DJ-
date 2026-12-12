package com.mochyy.mochymusic.playback.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Gain in dB, then linked per-frame limiter with immediate attack and gradual release. */
internal class SpeechLimiter(db: Int, sampleRate: Int) {
    private val boost = 10.0.pow(db.coerceIn(-12, 12) / 20.0).toFloat()
    private val release = (1f / (sampleRate.coerceAtLeast(1) * .060f)).coerceAtMost(1f)
    private var reduction = 1f

    fun apply(frame: ShortArray) {
        val peak = frame.maxOfOrNull { abs(it.toInt()) }?.toFloat() ?: return
        val boosted = peak * boost
        val limit = if (boosted > Ceiling) Ceiling / boosted else 1f
        reduction = min(limit, reduction + (1f - reduction) * release)
        val scale = boost * reduction
        for (i in frame.indices) {
            frame[i] = (frame[i] * scale).roundToInt().coerceIn(-Ceiling.toInt(), Ceiling.toInt()).toShort()
        }
    }

    companion object {
        // -3 dBFS sample peak; leaves headroom for mixing the attenuated music.
        const val Ceiling = 23197f
        fun ramp(from: Float, to: Float, fraction: Float): Float {
            val x = fraction.coerceIn(0f,1f)
            val eased = x*x*(3f - 2f*x)
            return (from + (to - from)*eased).coerceIn(0f,1f)
        }
    }
}
