package com.mochyy.mochymusic.playback.dj

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Gain in dB, then linked per-frame limiter with immediate attack and gradual release. */
internal class SpeechLimiter(db: Int, sampleRate: Int, private val balance: Boolean = false,
    profile: SpeechMasteringProfile? = null, channels: Int = 1) {
    private val boost = 10.0.pow(db.coerceIn(-12, 12) / 20.0).toFloat()
    private val release = (1f / (sampleRate.coerceAtLeast(1) * (profile?.releaseSeconds ?: .060f))).coerceAtMost(1f)
    private var reduction = 1f
    private val leveler = SpeechLeveler(sampleRate)
    private val mastering = profile?.takeUnless { it == SpeechMasteringProfile.NATURAL }
        ?.let { SpeechMastering(sampleRate, channels, it) }
    private val natural = profile == SpeechMasteringProfile.NATURAL
    private val ceiling = profile?.ceiling ?: if (balance) BalancedCeiling else Ceiling
    private val ceilingInt = ceiling.toInt()

    fun apply(frame: ShortArray) {
        if (frame.isEmpty()) return
        var maxSample = 0
        for (sample in frame) {
            val magnitude = abs(sample.toInt())
            if (magnitude > maxSample) maxSample = magnitude
        }
        val peak = maxSample.toFloat()
        val desiredGain = when {
            mastering != null -> mastering.gain(frame, boost, peak)
            natural -> boost
            balance -> (boost * leveler.gain(frame)).coerceAtMost(4f)
            else -> boost
        }
        val boosted = peak * desiredGain
        val limit = if (boosted > ceiling) ceiling / boosted else 1f
        reduction = min(limit, reduction + (1f - reduction) * release)
        val scale = desiredGain * reduction
        for (i in frame.indices) {
            // Quantize magnitude then restore sign: Float.roundToInt() alone
            // rounds half ties toward +infinity, so opposite channels could differ by one LSB.
            val sample = frame[i] * scale
            val rounded = if (sample < 0f) -(-sample).roundToInt() else sample.roundToInt()
            frame[i] = rounded.coerceIn(-ceilingInt, ceilingInt).toShort()
        }
    }

    companion object {
        // -3 dBFS sample peak; leaves headroom for mixing the attenuated music.
        const val Ceiling = 23197f
        // -5.2 dBFS sample peak for voice; reserves nominal headroom for music.
        const val BalancedCeiling = 18022f
        fun ramp(from: Float, to: Float, fraction: Float): Float {
            val x = fraction.coerceIn(0f,1f)
            val eased = x*x*(3f - 2f*x)
            return (from + (to - from)*eased).coerceIn(0f,1f)
        }
    }
}
