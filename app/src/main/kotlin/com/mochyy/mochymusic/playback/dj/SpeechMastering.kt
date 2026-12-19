package com.mochyy.mochymusic.playback.dj

import com.mochyy.mochymusic.playback.analysis.LoudnessMeter
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Local voice-only profiles. Limits are PCM sample peaks (not a true-peak
 * guarantee). Maximum music background remains 20%: even Radio's -3 dBFS
 * ceiling leaves nominal headroom for one attenuated music deck.
 */
internal enum class SpeechMasteringProfile(
    val id: String,
    val label: String,
    val targetLufs: Float,
    val ceiling: Float,
    val maxGain: Float,
    val compressorThreshold: Float,
    val ratio: Float,
    val releaseSeconds: Float
) {
    NATURAL("natural", "Natural", -17f, 18022f, 4f, 1f, 1f, .060f),
    ADAPTIVE("adaptive", "Adaptativo (recomendado)", -17f, 20643f, 5f, .48f, 1.5f, .030f),
    RADIO("radio", "Radio FM", -15.5f, 23197f, 5.5f, .45f, 2f, .025f);

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.id == value } ?: ADAPTIVE
    }
}

/**
 * A bounded active-speech gain estimator. It reuses the music analyzer's
 * BS.1770 K-weighting filters but deliberately does not collect song history.
 * One 100 ms weighted block is enough for short announcements; the gate stops
 * breath/noise gaps from driving gain upwards. The final limiter is separate.
 * Never changes the system/master volume, music deck, audio file or Fish cache.
 */
internal class SpeechMastering(
    sampleRate: Int,
    channels: Int,
    private val profile: SpeechMasteringProfile
) {
    private val meter = LoudnessMeter(sampleRate.coerceAtLeast(8000), channels, trackHistory = false)
    private val samples = FloatArray(channels)
    private val rate = sampleRate.coerceAtLeast(1)
    private val gainDown = (1f / (rate * .035f)).coerceAtMost(1f)
    private val gainUp = (1f / (rate * .085f)).coerceAtMost(1f)
    private val peakRelease = (1f / (rate * .025f)).coerceAtMost(1f)
    private var targetGain = 1f
    private var autoGain = 1f
    private var blockCount = 0
    private var activeFrames = 0
    private var totalFrames = 0
    private var envelope = 0f

    fun gain(frame: ShortArray, trim: Float, peak: Float): Float {
        if (frame.isEmpty() || frame.size != samples.size) return trim.coerceAtMost(profile.maxGain)
        var energy = 0f
        for (i in frame.indices) {
            val value = frame[i] / 32768f
            samples[i] = value
            energy += value * value
        }
        energy /= frame.size
        // The previous level is retained during pauses, like SpeechLeveler.
        val active = energy >= .000036f
        totalFrames++
        if (active) activeFrames++
        meter.add(samples, 1)
        if (meter.completedBlocks != blockCount) {
            blockCount = meter.completedBlocks
            val fraction = activeFrames.toFloat() / totalFrames.coerceAtLeast(1)
            val weighted = meter.latestBlockLufs
            if (fraction >= .30f && weighted.isFinite()) {
                // Ignore the silent part of a partly voiced block.
                val speechLevel = weighted - 10f * log10(fraction)
                val deltaDb = ((profile.targetLufs - speechLevel) * .85f).coerceIn(-8f, 9.54f)
                targetGain = 10.0.pow(deltaDb / 20.0).toFloat().coerceIn(.4f, 3f)
            }
            activeFrames = 0
            totalFrames = 0
        }
        if (active) {
            autoGain += (targetGain - autoGain) * if (targetGain < autoGain) gainDown else gainUp
        }
        val desired = (trim * autoGain).coerceAtMost(profile.maxGain)
        // Smooth linked peak-envelope compression before the hard safety limiter.
        val normalizedPeak = peak / 32768f * desired
        envelope = max(normalizedPeak, envelope + (normalizedPeak - envelope) * peakRelease)
        val threshold = profile.compressorThreshold
        val compressed = if (envelope > threshold) threshold + (envelope - threshold) / profile.ratio else envelope
        return desired * if (envelope > threshold) compressed / envelope else 1f
    }
}
