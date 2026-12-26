package com.mochyy.mochymusic.playback.audio

import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Original procedural percussion synthesizer and sample-accurate sequencer for Qore Live DJ.
 * Inspired by analog drum synthesis (DaisySP MIT concepts) and sample-timed sequencing
 * (MWEngine MIT concepts), written 100% natively in Kotlin with zero external audio samples,
 * zero extra AudioTrack, and zero heap allocations inside the PCM callback.
 */
internal class CrossmixBeatPlayer private constructor(
    val sampleRate: Int,
    val role: CrossmixRole,
    private val style: CrossmixStyle,
    private val beatFrames: Int,
    private val energy: Float,
    private val vocalSafe: Boolean,
) {
    private val kick = FloatArray(min(sampleRate / 5, beatFrames))
    private val closedHat = FloatArray(min(sampleRate / 18, beatFrames / 4).coerceAtLeast(16))
    private val openHat = FloatArray(min(sampleRate / 6, beatFrames / 2).coerceAtLeast(32))
    private val snare = FloatArray(min(sampleRate / 9, beatFrames / 2).coerceAtLeast(32))
    private val clap = FloatArray(min(sampleRate / 8, beatFrames / 2).coerceAtLeast(32))
    private val cymbal = FloatArray(min(sampleRate / 2, beatFrames * 2).coerceAtLeast(64))
    private val swoosh = FloatArray(min(sampleRate, beatFrames * 2).coerceAtLeast(64))

    init {
        synthesizeAll()
    }

    private fun synthesizeAll() {
        var seed = 0x4A1B_2C3D
        fun nextWhite(): Float {
            seed = seed * 1_664_525 + 1_013_904_223
            return (seed ushr 9) * (1f / 4_194_304f) - 1f
        }
        // Kick: phase-accumulated pitch-swept 148Hz -> 46Hz sine with crisp click transient
        var kickPhase = 0.0
        for (i in kick.indices) {
            val t = i.toDouble() / sampleRate
            val freq = 46.0 + 102.0 * exp(-t * 34.0)
            kickPhase += 2.0 * PI * freq / sampleRate
            val env = exp(-t * 13.5).toFloat()
            val click = if (i < sampleRate / 380) (1f - i * 380f / sampleRate) * 0.28f else 0f
            kick[i] = (sin(kickPhase).toFloat() * 0.88f + click) * env
        }
        // Closed & open hi-hat: high-pass metallic noise
        var prev = 0f
        for (i in closedHat.indices) {
            val w = nextWhite()
            val hp = (w - prev) * 0.5f
            prev = w
            val env = exp(-(i.toDouble() / sampleRate) * 65.0).toFloat()
            closedHat[i] = hp * env * 0.55f
        }
        prev = 0f
        for (i in openHat.indices) {
            val w = nextWhite()
            val hp = (w - prev) * 0.5f
            prev = w
            val env = exp(-(i.toDouble() / sampleRate) * 14.0).toFloat()
            openHat[i] = hp * env * 0.48f
        }
        // Snare: 185Hz body + bright noise burst
        prev = 0f
        for (i in snare.indices) {
            val t = i.toDouble() / sampleRate
            val w = nextWhite()
            val hp = (w - prev) * 0.5f
            prev = w
            val body = sin(2.0 * PI * 185.0 * t).toFloat() * exp(-t * 28.0).toFloat()
            val noise = hp * exp(-t * 20.0).toFloat()
            snare[i] = body * 0.45f + noise * 0.55f
        }
        // Clap: 3 micro-bursts + tail
        prev = 0f
        val burstGap = (sampleRate * 0.011f).roundToInt().coerceAtLeast(1)
        for (i in clap.indices) {
            val w = nextWhite()
            val bp = (w - prev) * 0.5f
            prev = w
            val burst = when {
                i < burstGap -> 1f - i.toFloat() / burstGap
                i < burstGap * 2 -> 1f - (i - burstGap).toFloat() / burstGap
                else -> exp(-((i - burstGap * 2).toDouble() / sampleRate) * 24.0).toFloat()
            }
            clap[i] = bp * burst * 0.62f
        }
        // Cymbal & swoosh
        prev = 0f
        for (i in cymbal.indices) {
            val w = nextWhite()
            val hp = (w - prev) * 0.5f
            prev = w
            val env = exp(-(i.toDouble() / sampleRate) * 5.2).toFloat()
            cymbal[i] = hp * env * 0.65f
        }
        prev = 0f
        for (i in swoosh.indices) {
            val w = nextWhite()
            val lp = prev + 0.16f * (w - prev)
            prev = lp
            val p = i.toFloat() / swoosh.lastIndex.coerceAtLeast(1)
            val env = sin(PI * p).toFloat() * p
            swoosh[i] = (w - lp) * env * 0.52f
        }
    }

    /**
     * Evaluates one mono sample at [frameFromSwap] (0 = exact bass-swap / drop frame).
     * Outgoing deck renders the build-up (`frameFromSwap < 0`); incoming deck renders
     * the impact/settle (`frameFromSwap >= 0`) so there is never a double hit at frame 0.
     */
    fun sample(frameFromSwap: Int, localMusicRms: Float): Float =
        transitionRawSample(frameFromSwap) * CrossmixMasterBalance.beatPlayerGain(localMusicRms, energy)

    /** Uncalibrated transition sample for the dynamic per-bus mixer. */
    fun transitionRawSample(frameFromSwap: Int): Float {
        if (beatFrames <= 0) return 0f
        var raw = 0f
        if (role == CrossmixRole.Outgoing) {
            // Build-up over the last 4 beats before swap
            val buildStart = -4 * beatFrames
            if (frameFromSwap !in buildStart until 0) return 0f
            val elapsed = frameFromSwap - buildStart
            val progress = elapsed.toFloat() / (4 * beatFrames)
            val beatPos = elapsed % beatFrames
            val halfPos = elapsed % (beatFrames / 2).coerceAtLeast(1)

            // Calm / vocal-heavy tracks get atmospheric swoosh only, never four-on-the-floor kick
            if (vocalSafe || energy < 0.38f || style == CrossmixStyle.AtmosphericDrop) {
                val swooshIdx = (progress * (swoosh.size - 1)).roundToInt()
                if (swooshIdx in swoosh.indices) raw += swoosh[swooshIdx] * 0.85f
            } else {
                when (style) {
                    CrossmixStyle.DrumRollRelease -> {
                        val div = when {
                            progress < 0.5f -> 2
                            progress < 0.75f -> 4
                            else -> 8
                        }
                        val step = (beatFrames / div).coerceAtLeast(1)
                        val idx = elapsed % step
                        if (idx in snare.indices) raw += snare[idx] * (0.45f + 0.55f * progress)
                        if (beatPos in kick.indices && progress < 0.75f) raw += kick[beatPos] * 0.55f
                    }
                    CrossmixStyle.BeatLoopImpact -> {
                        if (beatPos in kick.indices) raw += kick[beatPos] * 0.78f
                        if (halfPos in closedHat.indices && halfPos != beatPos) raw += closedHat[halfPos] * 0.55f
                        if (progress >= 0.75f) {
                            val idx = elapsed % (beatFrames / 4).coerceAtLeast(1)
                            if (idx in clap.indices) raw += clap[idx] * 0.65f
                        }
                    }
                    CrossmixStyle.ReverseCymbal -> {
                        val revIdx = ((1f - progress) * (cymbal.size - 1)).roundToInt()
                        if (revIdx in cymbal.indices) raw += cymbal[revIdx] * (0.35f + 0.75f * progress)
                        if (beatPos in kick.indices) raw += kick[beatPos] * 0.50f
                    }
                    else -> { // SignatureEchoDrop, ClubSweep
                        if (beatPos in kick.indices) raw += kick[beatPos] * 0.68f
                        if (halfPos in closedHat.indices && halfPos != beatPos) raw += closedHat[halfPos] * 0.45f
                        val swooshIdx = (progress * (swoosh.size - 1)).roundToInt()
                        if (swooshIdx in swoosh.indices) raw += swoosh[swooshIdx] * 0.45f
                    }
                }
            }
            return raw
        } else {
            // Incoming deck: clean impact at swap (frame 0) + smooth 2-beat settle fade-out
            val settleEnd = 2 * beatFrames
            if (frameFromSwap !in 0 until settleEnd) return 0f
            val fade = 1f - (frameFromSwap.toFloat() / settleEnd)
            if (frameFromSwap in cymbal.indices && style != CrossmixStyle.AtmosphericDrop) {
                raw += cymbal[frameFromSwap] * 0.72f
            }
            if (!vocalSafe && energy >= 0.42f) {
                val beatPos = frameFromSwap % beatFrames
                if (beatPos in kick.indices) raw += kick[beatPos] * 0.60f * fade
                val halfPos = frameFromSwap % (beatFrames / 2).coerceAtLeast(1)
                if (halfPos in openHat.indices && halfPos != beatPos) raw += openHat[halfPos] * 0.35f * fade
            }
            return raw * fade
        }
    }

    /** Calibrated active-window RMS of the primary kick/snare/clap hits (computed once off-callback). */
    val activeHitRms: Float by lazy {
        maxOf(
            CrossmixMasterBalance.activeWindowRms(kick, 0.01f),
            CrossmixMasterBalance.activeWindowRms(snare, 0.01f),
            0.22f,
        )
    }

    /** Raw normalized multi-bar percussion bus sample (0..~1) for dynamic gain calibration. */
    fun phraseRawSample(frameFromAnchor: Long, pulseCount: Int, pattern: String): Float {
        val length = beatFrames.toLong() * pulseCount
        if (frameFromAnchor < 0 || frameFromAnchor >= length) return 0f
        val pulse = (frameFromAnchor / beatFrames).toInt()
        val barPulse = pulse and 3
        val isFill = pulseCount >= 8 && pulse >= pulseCount - 2
        val pos = (frameFromAnchor % beatFrames).toInt()
        val half = beatFrames / 2
        val quarter = beatFrames / 4
        var raw = 0f
        fun hit(buf: FloatArray, offset: Int, gain: Float): Float =
            if (offset in buf.indices) buf[offset] * gain else 0f
        when (pattern) {
            "latin", "urban", "urbano" -> {
                raw += hit(kick, pos, 0.90f)
                raw += hit(kick, pos - quarter * 3, if (barPulse == 0 || barPulse == 2) 0.50f else 0.34f)
                raw += hit(clap, pos - half, if (barPulse == 1 || barPulse == 3) 0.78f else 0.52f)
                raw += hit(closedHat, pos - quarter, 0.58f)
                raw += hit(closedHat, pos - quarter * 3, 0.48f)
                if (isFill) raw += hit(snare, pos % quarter.coerceAtLeast(1), 0.52f)
            }
            "chill" -> {
                if (barPulse == 0 || barPulse == 2) raw += hit(kick, pos, 0.68f)
                raw += hit(closedHat, pos - half, 0.52f)
                if (barPulse == 3) raw += hit(clap, pos - quarter * 3, 0.42f)
            }
            "build" -> {
                raw += hit(kick, pos, 0.78f)
                val interval = when {
                    pulse >= pulseCount - 2 -> (beatFrames / 8).coerceAtLeast(1)
                    pulse >= pulseCount - 4 -> quarter.coerceAtLeast(1)
                    else -> half.coerceAtLeast(1)
                }
                raw += hit(snare, pos % interval, 0.66f)
                if (barPulse == 3) raw += hit(openHat, pos - half, 0.44f)
            }
            else -> { // club
                raw += hit(kick, pos, 0.96f)
                if (barPulse == 1 || barPulse == 3) raw += hit(clap, pos, 0.58f)
                raw += hit(closedHat, pos - half, 0.72f)
                raw += hit(openHat, pos - quarter * 3, if (barPulse == 3) 0.52f else 0.34f)
                if (isFill) raw += hit(snare, pos % quarter.coerceAtLeast(1), 0.50f)
            }
        }
        val fade = min(1f, min(frameFromAnchor / (sampleRate * 0.035f), (length - frameFromAnchor) / beatFrames.toFloat()))
        return raw * fade
    }

    /** Phrase playback is tied to a measured media pulse, never a wall-clock or a guessed bar.
     * Only the owned deck calls this. Multi-bar phrasing adds backbeats and fills while
     * keeping all samples pre-synthesized with zero per-frame allocations. */
    fun phraseSample(frameFromAnchor: Long, pulseCount: Int, pattern: String, localMusicRms: Float, intensity: Float): Float {
        if (intensity <= 0f) return 0f
        val raw = phraseRawSample(frameFromAnchor, pulseCount, pattern)
        if (raw == 0f) return 0f
        val safe = if (vocalSafe) 0.55f else 1f
        return raw * CrossmixMasterBalance.beatPlayerGain(localMusicRms, energy) * 2.15f *
            intensity.coerceIn(0f, 1.5f) * safe
    }

    companion object {
        fun prepare(
            role: CrossmixRole,
            style: CrossmixStyle,
            sampleRate: Int,
            beatMs: Double,
            energy: Float = 0.6f,
            vocalSafe: Boolean = false,
        ): CrossmixBeatPlayer? {
            if (!style.isDjProEligible || sampleRate !in 8_000..384_000 || beatMs !in 200.0..1_500.0) return null
            val frames = (sampleRate * beatMs / 1_000.0).roundToInt().coerceAtLeast(64)
            return CrossmixBeatPlayer(sampleRate, role, style, frames, energy.coerceIn(0f, 1f), vocalSafe).also { it.activeHitRms }
        }
    }
}
