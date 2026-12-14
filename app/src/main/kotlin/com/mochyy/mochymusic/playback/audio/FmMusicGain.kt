package com.mochyy.mochymusic.playback.audio

import kotlin.math.roundToInt

/** Independent FM attenuation, not a system volume or a persistent player setting. */
internal object FmMusicGain {
    const val MaxPercent = 20
    const val DefaultPercent = 6

    fun percentGain(percent: Int): Float = percent.coerceIn(0, MaxPercent) / 100f

    // Player volume already includes FM ducking. Limit the resulting output after ReplayGain / curve.
    // Unity leaves the original non-FM path exactly as it was.
    fun master(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

    fun outputGain(normal: Float, fm: Float, masterGain: Float = 1f): Float =
        if (fm.isFinite() && fm < 1f) master(normal).coerceAtMost(master(masterGain) * fm.coerceIn(0f, 1f)) else normal

    fun pcm16(sample: Short, gain: Float): Short {
        val safe = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 1f
        return (sample.toInt() * safe).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
}
