package com.mochyy.mochymusic.playback.dj

import kotlin.math.sqrt

/**
 * Linked, bounded speech RMS leveling. Gain moves slowly enough to avoid chasing
 * individual waveform peaks or amplifying pauses. Peak limiting follows separately.
 */
internal class SpeechLeveler(sampleRate: Int) {
    private val rate = sampleRate.coerceAtLeast(1)
    private val powerAttack = (1f / (rate * .045f)).coerceAtMost(1f)
    private val powerRelease = (1f / (rate * .40f)).coerceAtMost(1f)
    private val gainDown = (1f / (rate * .025f)).coerceAtMost(1f)
    private val gainUp = (1f / (rate * .30f)).coerceAtMost(1f)
    private var power = Target * Target
    private var currentGain = 1f

    fun gain(frame: ShortArray): Float {
        if (frame.isEmpty()) return currentGain
        var energy = 0f
        for (sample in frame) {
            val normalized = sample / 32768f
            energy += normalized * normalized
        }
        energy /= frame.size
        // Keep the previous gain through quiet gaps; never chase digital silence.
        if (energy < .000036f) return currentGain
        power += (energy - power) * if (energy > power) powerAttack else powerRelease
        val target = (Target / sqrt(power.coerceAtLeast(.000036f))).coerceIn(.25f, 2.5f)
        currentGain += (target - currentGain) * if (target < currentGain) gainDown else gainUp
        return currentGain
    }

    private companion object {
        const val Target = .14f
    }
}
