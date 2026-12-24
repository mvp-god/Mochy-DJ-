package com.mochyy.mochymusic.playback.dj

import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.sqrt

/**
 * Bounded post-limiter peak buckets for the single local voice clip.
 * Existing decoded frames fill the array; no additional audio read, clock,
 * decoder or sampling job. Position lookup avoids a decoder-ahead sample
 * being mistaken for the current audible phrase.
 */
internal class SpeechPositionEnvelope(private val sampleRate: Int) {
    private val framesPerBucket = (sampleRate / 25).coerceAtLeast(1)
    private val values = AtomicIntegerArray(1500) // 60 seconds at ~40 ms, ~6 KiB.
    private var frameCount = 0
    private var bucketIndex = 0
    private var peak = 0
    val hasFrames: Boolean get() = bucketIndex > 0 || frameCount > 0

    /** Audio thread only; one peak already available per processed PCM frame. */
    fun recordFrame(framePeak: Int) {
        if (bucketIndex >= values.length()) return
        peak = maxOf(peak, framePeak.coerceIn(0, 32768))
        frameCount++
        if (frameCount >= framesPerBucket) publish()
    }

    fun finish() {
        if (frameCount > 0 && bucketIndex < values.length()) publish()
    }

    private fun publish() {
        val level = sqrt(peak / 32768f).coerceIn(0f, 1f)
        // Zero means not observed; measured zero remains an actual value.
        values.set(bucketIndex++, level.toBits() + 1)
        frameCount = 0
        peak = 0
    }

    /** Playback monitor thread, not an estimate when the bucket is absent. */
    fun levelAt(positionMs: Long): Float? {
        if (sampleRate <= 0 || positionMs !in 0L..<60_000L) return null
        val bucket = (positionMs * sampleRate / 1000L / framesPerBucket).toInt()
        if (bucket !in 0 until values.length()) return null
        val bits = values.get(bucket)
        return if (bits == 0) null else Float.fromBits(bits - 1)
    }
}
