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
    private var observedFrames = 0L
    private var invalid = false

    data class Window(val startMs: Long, val rate: Int, val stereo: ShortArray) {
        val frames get() = stereo.size / 2
    }

    fun fits(budget: NeuralThermalPolicy.Budget): Boolean =
        budget.allowed && budget.windowSeconds >= seconds && (!tailRequested || budget.tail)

    fun discard() {
        invalid = true
        head = ShortArray(0)
        tail = ShortArray(0)
    }

    /** A head-only observation is not proof that an unseen ending was analyzed. */
    fun completeEvidence(wholeStream: Boolean): Boolean =
        !invalid && wholeStream && rate > 0 && (observedFrames <= capacity || tailRequested)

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
        observedFrames += source.remaining() / channels
        if (!tailRequested && frames >= capacity) return
        val copy = source.duplicate()
        // Stereo PCM can be copied in contiguous chunks instead of a modulo for every frame.
        if (channels == 2) {
            while (copy.remaining() >= 2) {
                val available = copy.remaining() / 2
                val headFrames = if (frames < capacity) min(available, capacity - frames.toInt()) else 0
                val count = if (tailRequested) min(available, capacity - (frames % capacity).toInt())
                    else headFrames
                if (count <= 0) break
                if (headFrames > 0) {
                    val headCount = min(headFrames, count)
                    copy.duplicate().get(head, frames.toInt() * 2, headCount * 2)
                }
                if (tailRequested) copy.get(tail, (frames % capacity).toInt() * 2, count * 2)
                else copy.position(copy.position() + count * 2)
                frames += count
            }
            return
        }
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
        if (complete && tailRequested && frames > capacity) {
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
    // Small immutable kernel cache: the same sample-rate conversion is used for both vocal
    // channels and often for both ends of a track. Never retain PCM or model tensors here.
    private val kernelCache = object : LinkedHashMap<Pair<Int, Int>, Array<FloatArray>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, Array<FloatArray>>?) = size > 4
    }

    @Synchronized private fun kernels(inputRate: Int, rate: Int): Array<FloatArray> =
        kernelCache.getOrPut(inputRate to rate) {
            val cutoff = min(1.0, rate.toDouble() / inputRate) * 0.94
            Array(Phases) { phase ->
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
        }

    /** Band-limited polyphase interpolation; cancellation also covers the equal-rate path. */
    fun resample(window: NeuralPcmCapture.Window, rate: Int, channel: Int, allowed: () -> Boolean): FloatArray? {
        require(rate == 22_050 || rate == 44_100)
        require(channel in -1..1)
        if (!allowed()) return null
        val count = (window.frames.toLong() * rate / window.rate).toInt()
        if (count <= 0) return FloatArray(0)
        val data = window.stereo
        fun sample(frame: Int): Float {
            // Most taps are already in range: avoid two modulo operations per sample.
            val index = (if (frame in 0 until window.frames) frame else reflect(frame, window.frames)) * 2
            return if (channel < 0) (data[index].toInt() + data[index + 1].toInt()) / 65536f
                else data[index + channel] / 32768f
        }
        val result = FloatArray(count)
        if (rate == window.rate) {
            for (index in result.indices) {
                if (index % 1024 == 0 && !allowed()) return null
                result[index] = sample(index)
            }
        } else {
            val step = window.rate.toDouble() / rate
            val table = kernels(window.rate, rate)
            for (index in result.indices) {
                if (index % 1024 == 0 && !allowed()) return null
                val pos = index * step
                val center = floor(pos).toInt()
                val fraction = ((pos - center) * Phases).toInt().coerceIn(0, Phases - 1)
                val w = table[fraction]
                var value = 0f
                for (tap in w.indices) value += sample(center + tap - Radius + 1) * w[tap]
                result[index] = value.coerceIn(-1f, 1f)
            }
        }
        return result.takeIf { allowed() }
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
                val index = center + i - size / 2
                real[reverse[i]] = input[if (index in input.indices) index else reflect(index, input.size)] * hann[i]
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

    private val melWeights by lazy {
        val edges = DoubleArray(130) { hz(mel(30.0) + (mel(11_000.0) - mel(30.0)) * it / 129) }
        val bins = 513
        Array(128) { band ->
            val left = edges[band]; val peak = edges[band + 1]; val right = edges[band + 2]
            val first = floor(left * 1024 / 22050).toInt().coerceIn(0, bins - 1)
            val last = ceil(right * 1024 / 22050).toInt().coerceIn(first, bins - 1)
            first to FloatArray(last - first + 1) { j ->
                val h = (first + j) * 22050.0 / 1024
                max(0.0, min((h - left) / (peak - left), (right - h) / (right - peak))).toFloat()
            }
        }
    }

    data class Mel(val frames: Int, val data: FloatArray)
    fun mel(input: FloatArray, allowed: () -> Boolean): Mel? {
        if (input.size < 1024) return null
        val frames = input.size / 441 + 1
        if (frames !in 1..1500) return null
        val weights = melWeights
        val bins = 513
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
    /** One fixed-size model input per sequential job, not one 15 MiB allocation per window. */
    internal class VocalWorkspace {
        private val input by lazy {
            java.nio.ByteBuffer.allocateDirect(2 * VocalBins * VocalFrames * 4)
                .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        }
        private var previousFrames = 0
        fun prepare(frames: Int): java.nio.FloatBuffer {
            require(frames in 1..VocalFrames)
            // The model requires 960 frames; clear old data when the next window is shorter.
            if (frames < previousFrames) {
                for (band in 0 until 2 * VocalBins)
                    for (frame in frames until previousFrames) input.put(band * VocalFrames + frame, 0f)
            }
            previousFrames = frames
            input.clear()
            return input
        }
    }
    fun vocal(window: NeuralPcmCapture.Window, workspace: VocalWorkspace = VocalWorkspace(), allowed: () -> Boolean): Vocal? {
        val frameCount = (window.frames.toLong() * 44100 / window.rate / 1024 + 1).toInt()
        if (frameCount !in 1..VocalFrames) return null
        if (!allowed()) return null
        val buffer = workspace.prepare(frameCount)
        val fft = Fft(4096)
        val mag = FloatArray(VocalBins)
        for (channel in 0..1) {
            if (!allowed()) return null
            val input = resample(window, 44100, channel, allowed) ?: return null
            for (frame in 0 until frameCount) {
                if (frame % 16 == 0 && !allowed()) return null
                fft.magnitude(input, frame * 1024, mag)
                for (bin in mag.indices) buffer.put((channel * VocalBins + bin) * VocalFrames + frame, mag[bin])
            }
        }
        return Vocal(frameCount, buffer)
    }
}
