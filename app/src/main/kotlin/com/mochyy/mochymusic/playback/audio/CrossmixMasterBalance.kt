package com.mochyy.mochymusic.playback.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Qore Master Balance coordinator for Performance / Qore Live DJ mode.
 *
 * Guarantees:
 * 1. Independent dry music, wet FX returns (echo/reverb), BeatPlayer percussion,
 *    and DJ Drops so lowering the dry fader never kills wet tails or accents.
 * 2. Local RMS-relative percussion gain (-8 to -12 dB reference below local music RMS).
 * 3. Correlated-peak joint headroom limiting across both Android audio tracks
 *    (evaluating both linear correlated sum `self + partner` and RMS sum so peaks
 *    never clip without blanket attenuation of the whole app).
 */
internal object CrossmixMasterBalance {
    const val JointCeiling = 0.89125f
    const val MasterCeiling = JointCeiling
    const val MasterKnee = 0.78f

    /** Normalized PCM values, cumulative over one armed event. No allocation during rendering. */
    class Meter {
        @Volatile var peak = 0f
            private set
        @Volatile var samples = 0L
            private set
        @Volatile private var squares = 0.0
        @Volatile var activeSamples = 0L
            private set
        @Volatile private var activeSquares = 0.0
        val rms: Float get() = sqrt(squares / samples.coerceAtLeast(1)).toFloat()
        /** RMS measured exclusively on active non-silent frames (|x| > 0.005), never diluted by rests. */
        val activeRms: Float get() = if (activeSamples > 0L) sqrt(activeSquares / activeSamples).toFloat() else 0f
        fun observe(value: Float) {
            if (!value.isFinite()) return
            val a = abs(value)
            peak = max(peak, a)
            squares += value.toDouble() * value
            samples++
            if (a > 0.005f) {
                activeSquares += value.toDouble() * value
                activeSamples++
            }
        }
    }

    /** A common instantaneous master attenuation is attributable to each layer from the same
     * frame; for the final nonlinear soft limiter use the actual output/input ratio. */
    fun limiterRatio(input: Float, output: Float): Float =
        if (abs(input) > 1e-7f) (output / input).coerceIn(0f, 1f) else 1f

    /** Smooth soft-knee limiter (Knee = 0.89) matching Engine.limit() for click-free additive mixing. */
    fun softLimit(x: Float, knee: Float = 0.89f): Float {
        val a = abs(x)
        if (a <= knee) return x
        val over = (a - knee) / (1f - knee)
        val shaped = knee + (1f - knee) * (over / (1f + over))
        return if (x < 0f) -shaped else shaped
    }

    /** -1 dBFS (~0.891) soft-knee master peak limiter preventing digital clipping even at +10 dB trim. */
    fun masterLimit(x: Float, knee: Float = MasterKnee, ceiling: Float = MasterCeiling): Float {
        val a = abs(x)
        if (a <= knee) return x
        val span = (ceiling - knee).coerceAtLeast(0.02f)
        val over = (a - knee) / span
        val shaped = knee + span * (over / (1f + over))
        return if (x < 0f) -shaped else shaped
    }

    /** Soft-knee bus compressor for sample layers (drops/beat) to preserve punch without harsh clipping. */
    fun softBusCompress(x: Float, threshold: Float = 0.52f, ratio: Float = 3.2f): Float {
        val a = abs(x)
        if (a <= threshold) return x
        val compressed = threshold + (a - threshold) / ratio
        val bounded = compressed.coerceAtMost(0.95f)
        return if (x < 0f) -bounded else bounded
    }

    fun dbToLinear(db: Float): Float =
        if (db.isFinite()) Math.pow(10.0, db.coerceIn(-60f, 14f) / 20.0).toFloat() else 1f

    fun linearToDb(linear: Float): Float =
        if (linear.isFinite() && linear > 1e-6f) (20.0 * kotlin.math.log10(linear.toDouble())).toFloat() else -96f

    /** Active-window RMS over non-silent samples (offline calibration outside audio callback). */
    fun activeWindowRms(samples: FloatArray, threshold: Float = 0.01f): Float {
        var sum = 0.0
        var count = 0
        for (s in samples) {
            if (s.isFinite() && abs(s) > threshold) {
                sum += s.toDouble() * s
                count++
            }
        }
        return if (count > 0) sqrt(sum / count).toFloat() else 0f
    }

    /**
     * Dynamic bus gain formula (P02-A02):
     * gAuto = (RMS_dry_ref * 10^(targetRelDb/20)) / max(RMS_sample_active, epsilon)
     * gTotal = gAuto * 10^(trimDb/20) when not muted.
     * Auto Balance ON adapts RMS_dry_ref to the playing track; OFF uses a fixed 0.22 reference.
     */
    fun dynamicBusGain(
        dryRms: Float,
        sampleActiveRms: Float,
        targetRelDb: Float,
        trimDb: Float,
        autoBalance: Boolean,
        muted: Boolean,
        maxLinearGain: Float = 7.5f,
    ): Float {
        if (muted) return 0f
        val safeDry = if (dryRms.isFinite() && dryRms > 0f) dryRms else 0.22f
        val refDry = if (autoBalance) safeDry.coerceIn(0.08f, 0.45f) else 0.22f
        val safeSample = if (sampleActiveRms.isFinite()) sampleActiveRms.coerceAtLeast(0.05f) else 0.22f
        val gAuto = (refDry * dbToLinear(targetRelDb)) / safeSample
        val gTrim = dbToLinear(trimDb.coerceIn(-18f, 10f))
        return (gAuto * gTrim).coerceIn(0f, maxLinearGain)
    }


    /**
     * Computes BeatPlayer gain relative to local music RMS (~ -8 to -12 dB reference).
     * Never exceeds safe ceiling even during quiet passages.
     */
    fun beatPlayerGain(localMusicRms: Float, energy: Float): Float {
        val rms = if (localMusicRms.isFinite()) localMusicRms.coerceIn(0.05f, 0.85f) else 0.25f
        val energyFactor = 0.25f + energy.coerceIn(0f, 1f) * 0.15f // -12 dB (0.25) to -8 dB (0.40)
        return (rms * energyFactor * 1.35f).coerceIn(0.06f, 0.34f)
    }

    /**
     * Combines independent dry music, wet FX returns (echo/reverb/noise), and BeatPlayer/Drop
     * layers so wet tails survive even when [dryGain] or [dryTaper] fades toward zero.
     */
    fun combineLayers(
        dry: Float,
        wet: Float,
        percussion: Float,
        dryGain: Float,
        dryTaper: Float,
        wetTailGain: Float = 1f,
    ): Float {
        val dryOut = dry * dryGain.coerceIn(0f, 1.25f) * dryTaper.coerceIn(0f, 1f)
        val wetOut = wet * wetTailGain.coerceIn(0f, 1f)
        return dryOut + wetOut + percussion
    }

    /**
     * Coordinated gain reduction when two decks sum in Android's AudioTrack mixer.
     * Uses worst-case correlated linear sum (`selfPeak + partnerPeak`) blended with
     * uncorrelated RMS so correlated peaks cannot clip past [ceiling].
     */
    fun coordinatedDuckGain(
        selfPeak: Float,
        partnerPeak: Float,
        ceiling: Float = JointCeiling,
    ): Float {
        val a = if (selfPeak.isFinite()) abs(selfPeak) else 0f
        val b = if (partnerPeak.isFinite()) abs(partnerPeak) else 0f
        val rms = sqrt(a * a + b * b)
        val rmsGain = if (rms > ceiling && rms > 0.0001f) ceiling / rms else 1f
        val correlated = a + b
        val corrCeiling = max(ceiling, JointCeiling)
        val corrGain = if (a > 0.001f && b > 0.001f && correlated > corrCeiling) corrCeiling / correlated else 1f
        return kotlin.math.min(rmsGain, corrGain).coerceIn(0.25f, 1f)
    }
}
