package com.mochyy.mochymusic.crossmix

/** downmixes pcm 16 to mono and resamples it to the analyser's rate, carrying phase between calls */
internal class MonoResampler {
    private val out = FloatArray(8_192)
    private var samples = ShortArray(0)
    private var count = 0
    private var position = 0.0
    private var previous = 0f
    // Conservative peak level from the actual channels, not their summed/downmixed value:
    // anti-phase stereo can look silent in mono even though its original signal is loud.
    private val peakLevels = FloatArray((NativeAnalysisPolicy.MaxTrackMs / 1000).toInt() + 2)
    private var samplesOut = 0L

    fun measuredPeakLevels(): FloatArray =
        peakLevels.copyOf((samplesOut / StreamingTrackAnalyzer.SampleRate).toInt().coerceAtMost(peakLevels.size))

    fun push(pcm: java.nio.ShortBuffer, channels: Int, inputRate: Int, analyzer: StreamingTrackAnalyzer) {
        val step = inputRate.toDouble() / StreamingTrackAnalyzer.SampleRate
        val frames = pcm.remaining() / channels
        val total = frames * channels
        if (total <= 0) return
        if (samples.size < total) samples = ShortArray(total)
        pcm.get(samples, 0, total)
        val invScale = 1f / (32_768f * channels)
        var idx = 0
        for (frame in 0 until frames) {
            var sum = 0
            var peak = 0
            for (c in 0 until channels) {
                val sample = samples[idx++].toInt()
                sum += sample
                peak = maxOf(peak, kotlin.math.abs(sample))
            }
            val second = (samplesOut / StreamingTrackAnalyzer.SampleRate).toInt()
            val level = peak / 32_768f
            if (second in peakLevels.indices) peakLevels[second] = maxOf(peakLevels[second], level)
            // Include frames bordering second boundaries in both buckets to avoid overly optimistic silence.
            if (second > 0 && second < peakLevels.size && samplesOut % StreamingTrackAnalyzer.SampleRate < 4) {
                peakLevels[second - 1] = maxOf(peakLevels[second - 1], level)
            }
            val current = sum * invScale
            // emit every output sample that falls between the previous input sample and this one
            while (position <= 1.0) {
                out[count++] = previous + (current - previous) * position.toFloat()
                samplesOut++
                if (count == out.size) { analyzer.feed(out, count); count = 0 }
                position += step
            }
            position -= 1.0
            previous = current
        }
        if (count > 0) { analyzer.feed(out, count); count = 0 }
    }
}
