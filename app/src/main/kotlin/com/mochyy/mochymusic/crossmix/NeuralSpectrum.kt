package com.mochyy.mochymusic.crossmix

import java.nio.ShortBuffer
import kotlin.math.*

/** Only bounded windows of already decoded PCM; the playback stream is never altered. */
internal class NeuralPcmCapture(private val seconds: Int, private val tailRequested: Boolean) {
    private var rate = 0
    private var capacity = 0
    private var head = ShortArray(0)
    private var tail = ShortArray(0)
    private var frames = 0L
    private var invalid = false

    data class Window(val startMs: Long, val rate: Int, val stereo: ShortArray) {
        val frames get() = stereo.size / 2
    }

    fun consume(source: ShortBuffer, channels: Int, inputRate: Int) {
        if (invalid) return
        if (channels !in 1..2 || inputRate !in 22_050..96_000 || seconds !in 8..18 ||
            (rate != 0 && rate != inputRate)) {
            invalid = true
            head = ShortArray(0)
            tail = ShortArray(0)
            return
        }
        if (rate == 0) {
            rate = inputRate
            capacity = rate * seconds
            head = ShortArray(capacity * 2)
            if (tailRequested) tail = ShortArray(capacity * 2)
        }
        if (!tailRequested && frames >= capacity) return
        val copy = source.duplicate()
        while (copy.remaining() >= channels) {
            val left = copy.get()
            val right = if (channels == 2) copy.get() else left
            if (frames < capacity) {
                val index = frames.toInt() * 2
                head[index] = left
                head[index + 1] = right
            }
            if (tailRequested) {
                val index = (frames % capacity).toInt() * 2
                tail[index] = left
                tail[index + 1] = right
            }
            frames++
            if (!tailRequested && frames >= capacity) break
        }
    }

    fun windows(complete: Boolean): List<Window> {
        if (invalid || rate == 0 || frames < rate * 8L) return emptyList()
        val n = min(frames, capacity.toLong()).toInt()
        val result = mutableListOf(Window(0L, rate, head.copyOf(n * 2)))
        // Never label a partially decoded stream as the tail of a track.
        if (complete && tailRequested && frames >= capacity * 2L) {
            val ordered = ShortArray(capacity * 2)
            val pivot = (frames % capacity).toInt() * 2
            tail.copyInto(ordered, 0, pivot, tail.size)
            tail.copyInto(ordered, tail.size - pivot, 0, pivot)
            result += Window((frames - capacity) * 1000L / rate, rate, ordered)
        }
        return result
    }
}

/**
 * Original bounded PCM frontend, derived from published model input specifications.
 * Beat: 22.05 kHz, 1024 FFT, 441 hop, 128 unnormalized Slaney filters,
 * periodic Hann, reflect center padding, log1p(1000*magnitude / sqrt(1024)).
 * Vocal: stereo 44.1 kHz, 4096 FFT, 1024 hop, raw magnitude, 960 frames.
 */
internal object NeuralSpectrum {
    private const val Radius = 12
    private const val Phases = 128
    private fun reflect(index: Int, size: Int): Int {
        if (size <= 1) return 0
        val period = (size - 1) * 2
        val mapped = ((index % period) + period) % period
        return if (mapped < size) mapped else period - mapped
    }
    /** Band-limited polyphase interpolation, not decimation. Channel -1 is mono. */
    fun resample(window: NeuralPcmCapture.Window, rate: Int, channel: Int): FloatArray {
        require(rate == 22_050 || rate == 44_100)
        val count = (window.frames.toLong() * rate / window.rate).toInt()
        if (count <= 0) return FloatArray(0)
        val data = window.stereo
        fun sample(frame: Int): Float {
            val index = reflect(frame, window.frames) * 2
            return if (channel < 0) (data[index].toInt() + data[index + 1].toInt()) / 65536f
                else data[index + channel] / 32768f
        }
        if (rate == window.rate) return FloatArray(count) { sample(it) }
        val step = window.rate.toDouble() / rate
        val cutoff = min(1.0, rate.toDouble() / window.rate) * 0.94
        val kernels = Array(Phases) { phase ->
            val fraction = phase.toDouble() / Phases
            val weights = FloatArray(Radius * 2)
            for (i in weights.indices) {
                val x = (i - Radius + 1) - fraction
                val sinc = if (abs(x) < 1e-8) cutoff else sin(PI * cutoff * x) / (PI * x)
                val taper = 0.5 + 0.5 * cos(PI * x / Radius)
                weights[i] = (sinc * taper).toFloat()
            }
            val sum = weights.sum().takeIf { abs(it) > 1e-6f } ?: 1f
            FloatArray(weights.size) { weights[it] / sum }
        }
        return FloatArray(count) { index ->
            val pos = index * step
            val center = floor(pos).toInt()
            val fraction = ((pos - center) * Phases).toInt().coerceIn(0, Phases - 1)
            val w = kernels[fraction]
            var value = 0f
            for (tap in w.indices) value += sample(center + tap - Radius + 1) * w[tap]
            value.coerceIn(-1f, 1f)
        }
    }
    private class Fft(val size: Int) {
        private val real = FloatArray(size)
        private val imag = FloatArray(size)
        private val bits = Integer.numberOfTrailingZeros(size)
        private val reverse = IntArray(size) { Integer.reverse(it) ushr (32 - bits) }
        private val hann = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
        private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
        private val sines = FloatArray(size / 2) { (-sin(2 * PI * it / size)).toFloat() }
        fun magnitude(input: FloatArray, center: Int, target: FloatArray) {
            for (i in 0 until size) {
                real[reverse[i]] = input[reflect(center + i - size / 2, input.size)] * hann[i]
                imag[reverse[i]] = 0f
            }
            var length = 2
            while (length <= size) {
                val half = length / 2
                val stride = size / length
                var offset = 0
                while (offset < size) {
                    for (j in 0 until half) {
                        val a = offset + j
                        val b = a + half
                        val t = j * stride
                        val rr = real[b] * cosines[t] - imag[b] * sines[t]
                        val ii = real[b] * sines[t] + imag[b] * cosines[t]
                        real[b] = real[a] - rr
                        imag[b] = imag[a] - ii
                        real[a] += rr
                        imag[a] += ii
                    }
                    offset += length
                }
                length *= 2
            }
            for (i in target.indices) target[i] = sqrt(real[i] * real[i] + imag[i] * imag[i])
        }
    }
    private fun mel(hz: Double): Double =
        if (hz < 1000.0) hz / (200.0 / 3) else 15.0 + ln(hz / 1000.0) / (ln(6.4) / 27.0)
    private fun hz(mel: Double): Double =
        if (mel < 15.0) mel * (200.0 / 3) else 1000.0 * exp((mel - 15.0) * ln(6.4) / 27.0)

    data class Mel(val frames: Int, val data: FloatArray)
    fun mel(input: FloatArray, allowed: () -> Boolean): Mel? {
        if (input.size < 1024) return null
        val frames = input.size / 441 + 1
        if (frames !in 1..1500) return null
        val edges = DoubleArray(130) { hz(mel(30.0) + (mel(11_000.0) - mel(30.0)) * it / 129) }
        val bins = 513
        val weights = Array(128) { band ->
            val left = edges[band]; val peak = edges[band + 1]; val right = edges[band + 2]
            val first = floor(left * 1024 / 22050).toInt().coerceIn(0, bins - 1)
            val last = ceil(right * 1024 / 22050).toInt().coerceIn(first, bins - 1)
            first to FloatArray(last - first + 1) { j ->
                val h = (first + j) * 22050.0 / 1024
                max(0.0, min((h - left) / (peak - left), (right - h) / (right - peak))).toFloat()
            }
        }
        val result = FloatArray(frames * 128)
        val fft = Fft(1024)
        val mag = FloatArray(bins)
        for (frame in 0 until frames) {
            if (frame % 16 == 0 && !allowed()) return null
            fft.magnitude(input, frame * 441, mag)
            for (band in 0 until 128) {
                val (first, w) = weights[band]
                var energy = 0.0
                for (j in w.indices) energy += w[j] * mag[first + j] / 32.0
                result[frame * 128 + band] = ln1p(1000.0 * max(energy, 1e-10)).toFloat()
            }
        }
        return Mel(frames, result)
    }

    const val VocalBins = 2049
    const val VocalFrames = 960
    data class Vocal(val frames: Int, val buffer: java.nio.FloatBuffer)
    fun vocal(window: NeuralPcmCapture.Window, allowed: () -> Boolean): Vocal? {
        val frameCount = (window.frames.toLong() * 44100 / window.rate / 1024 + 1).toInt()
        if (frameCount !in 1..VocalFrames) return null
        val buffer = java.nio.ByteBuffer.allocateDirect(2 * VocalBins * VocalFrames * 4)
            .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        val fft = Fft(4096)
        val mag = FloatArray(VocalBins)
        for (channel in 0..1) {
            if (!allowed()) return null
            val input = resample(window, 44100, channel)
            for (frame in 0 until frameCount) {
                if (frame % 16 == 0 && !allowed()) return null
                fft.magnitude(input, frame * 1024, mag)
                for (bin in mag.indices) buffer.put((channel * VocalBins + bin) * VocalFrames + frame, mag[bin])
            }
        }
        return Vocal(frameCount, buffer)
    }
}
