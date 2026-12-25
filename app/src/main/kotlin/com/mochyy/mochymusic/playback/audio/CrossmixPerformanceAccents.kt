package com.mochyy.mochymusic.playback.audio

import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** One short original mono transient, prepared by arm(), never by the PCM callback.
 * Frame offsets are relative to the outgoing deck's swap. Reversal and subdivisions
 * reuse the same buffer, so neither requires another player or a running timer.
 */
internal class CrossmixPerformanceAccents private constructor(
    val rate: Int,
    private val style: CrossmixStyle,
    private val beatFrames: Int,
) {
    private val roll = style == CrossmixStyle.DrumRollRelease
    private val impact = style == CrossmixStyle.BeatLoopImpact
    private val samples = FloatArray(
        if (roll) min(rate / 12, beatFrames / 8) else min(rate / 3, beatFrames),
    )

    init {
        var seed = 1_104_729
        var previous = 0f
        for (i in samples.indices) {
            seed = seed * 1_664_525 + 1_013_904_223
            val white = (seed ushr 9) * (1f / 4_194_304f) - 1f
            val bright = (white - previous) * 0.5f
            previous = white
            val time = i.toDouble() / rate
            val decay = 1f - i.toFloat() / samples.lastIndex
            val envelope = min(1f, i * 500f / rate) * decay * decay
            val source = when {
                roll -> 0.074f * white + 0.055f * sin(2 * PI * 187 * time).toFloat()
                impact -> 0.042f * bright + 0.114f * sin(2 * PI * (108 - 84 * time) * time).toFloat()
                else -> 0.16f * bright
            }
            samples[i] = source * envelope
        }
    }

    fun sample(frame: Int): Float {
        if (roll) {
            if (frame !in -2 * beatFrames until 0) return 0f
            val elapsed = frame + 2 * beatFrames
            val period = if (elapsed < beatFrames) beatFrames / 4 else beatFrames / 8
            val index = (elapsed % beatFrames) % period
            return if (index < samples.size) samples[index] * (0.4f + 0.3f * elapsed / beatFrames) else 0f
        }
        val index = if (style == CrossmixStyle.ReverseCymbal && frame < 0) -1 - frame else frame
        return if (index in samples.indices) samples[index] else 0f
    }

    companion object {
        fun prepare(role: CrossmixRole, style: CrossmixStyle, rate: Int, beatMs: Double): CrossmixPerformanceAccents? {
            if (role != CrossmixRole.Outgoing || rate !in 8_000..384_000 || beatMs !in 100.0..2_000.0) return null
            return when (style) {
                CrossmixStyle.SignatureEchoDrop, CrossmixStyle.ReverseCymbal,
                CrossmixStyle.DrumRollRelease, CrossmixStyle.BeatLoopImpact ->
                    CrossmixPerformanceAccents(rate, style, (rate * beatMs / 1_000.0).roundToInt())
                else -> null
            }
        }
    }
}
