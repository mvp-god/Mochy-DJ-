package com.mochyy.mochymusic.crossmix

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import kotlin.math.*

internal data class NeuralSegment(
    val startMs: Long,
    val endMs: Long,
    val beats: LongArray,
    val downbeats: LongArray,
    val bpm: Float,
    val confidence: Float,
    // Per second; -1 is unknown, not silence.
    val voice: FloatArray,
)

internal data class NeuralEvidence(val complete: Boolean, val segments: List<NeuralSegment>) {
    fun vocalAt(ms: Long): Float? {
        var measured: Float? = null
        for (s in segments) {
            if (ms < s.startMs || ms >= s.endMs) continue
            val index = ((ms - s.startMs) / 1000).toInt()
            val value = s.voice.getOrNull(index)?.takeIf { it.isFinite() && it in 0f..1f } ?: continue
            // Overlapping measured windows must not hide a vocal peak or treat unknown as silence.
            measured = measured?.let { max(it, value) } ?: value
        }
        return measured
    }

    /** Only require quiet when the ENTIRE proposed speech window has neural evidence. */
    fun quiet(startMs: Long, endMs: Long): Boolean? {
        if (startMs < 0L || endMs <= startMs || endMs - startMs > 30_000L) return null
        var cursor = startMs
        var peak = 0f
        while (cursor < endMs) {
            val voice = vocalAt(cursor) ?: return null
            peak = max(peak, voice)
            cursor += 250
        }
        val last = vocalAt(endMs - 1) ?: return null
        return max(peak, last) < 0.35f
    }

    /**
     * Preserve bar/section indices and the native grid outside the measured regions.
     * Neural beat candidates only refine comparable, nearby native beats; they never
     * invent an entire song grid from an 18-second sample.
     */
    fun enhance(base: TrackAnalysis): TrackAnalysis {
        val beats = base.beatsMs.copyOf()
        val baseBpm = base.bpm
        for (segment in segments) {
            if (segment.confidence < 0.65f || segment.bpm <= 0f || baseBpm == null ||
                abs(segment.bpm / baseBpm - 1f) > 0.09f) continue
            for (i in beats.indices) {
                val old = beats[i]
                if (old < segment.startMs + 400 || old >= segment.endMs - 400) continue
                val near = segment.beats.minByOrNull { abs(it - old) } ?: continue
                if (abs(near - old) > 115L) continue
                // Downbeats refine an existing bar only if the measured downbeat agrees.
                if (i in base.barBeats && segment.downbeats.none { abs(it - near) <= 120L }) continue
                if ((i == 0 || near > beats[i - 1] + 100L) &&
                    (i == beats.lastIndex || near < beats[i + 1] - 100L)) beats[i] = near
            }
        }
        val measured = FloatArray(base.vocal.size) { index -> vocalAt(index * 1000L + 500L) ?: -1f }
        return base.copy(beatsMs = beats, neuralVocal = measured)
    }
}

internal class NeuralModelUnavailableException : IllegalStateException()

/** One active RunOptions owned by the inference thread. Cancel only sets ORT's flag;
 * never close its native handle, tensor or session concurrently with session.run. */
internal class NeuralRunCancellation {
    private val lock = Any()
    @Volatile var cancelled = false
        private set
    private var active: OrtSession.RunOptions? = null

    fun cancel() = synchronized(lock) {
        cancelled = true
        // ORT documents setTerminate as terminating incomplete runs sharing this instance.
        active?.let { runCatching { it.setTerminate(true) } }
        Unit
    }

    fun <T> run(block: (OrtSession.RunOptions) -> T): T = OrtSession.RunOptions().use { options ->
        synchronized(lock) {
            check(!cancelled) { "Inference cancelled" }
            active = options
        }
        try {
            block(options)
        } finally {
            synchronized(lock) { active = null }
        }
    }
}

internal object NeuralInference {
    data class BeatGrid(val beats: LongArray, val downbeats: LongArray, val bpm: Float, val confidence: Float)

    /** Local positive maxima, at least 220ms apart. */
    fun peaks(logits: FloatArray): IntArray {
        val result = ArrayList<Int>()
        for (i in 0 until logits.size) {
            val value = logits[i]
            if (!value.isFinite() || value <= 0f) continue
            if ((max(0, i - 3)..min(logits.lastIndex, i + 3)).any { j ->
                    j != i && (logits[j] > value || (logits[j] == value && j < i))
                }) continue
            if (result.isNotEmpty() && i - result.last() < 11) {
                if (value > logits[result.last()]) result[result.lastIndex] = i
            } else result += i
        }
        return result.toIntArray()
    }

    fun grid(beat: FloatArray, down: FloatArray, startMs: Long): BeatGrid? {
        val b = peaks(beat)
        if (b.size < 9) return null
        val intervals = b.asList().zipWithNext { a, c -> c - a }.sorted()
        val median = intervals[intervals.size / 2].toDouble()
        if (median <= 0.0) return null
        val bpm = (3000.0 / median).toFloat()
        if (bpm !in 40f..220f) return null
        val stable = intervals.count { abs(it - median) <= median * 0.16 } / intervals.size.toFloat()
        val mean = b.map { 1.0 / (1.0 + exp(-beat[it].toDouble())) }.average().toFloat()
        val confidence = stable * mean
        val ms = LongArray(b.size) { startMs + b[it] * 20L }
        val downs = peaks(down).asList().mapNotNull { frame ->
            val target = startMs + frame * 20L
            ms.minByOrNull { abs(it - target) }?.takeIf { abs(it - target) <= 100L }
        }.distinct().sorted().toLongArray()
        return BeatGrid(ms, downs, bpm, confidence)
    }

    private fun options(threads: Int) = OrtSession.SessionOptions().apply {
        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        setIntraOpNumThreads(threads)
        addConfigEntry("session.intra_op.allow_spinning", "0")
        addConfigEntry("session.inter_op.allow_spinning", "0")
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        setCPUArenaAllocator(false)
        setMemoryPatternOptimization(false)
    }

    private fun beat(session: OrtSession, window: NeuralPcmCapture.Window,
                     allowed: () -> Boolean, metrics: NeuralJobMetrics, cancellation: NeuralRunCancellation): BeatGrid? {
        val mel = metrics.timed(NeuralStage.BEAT_PREPARE) {
            NeuralSpectrum.resample(window, 22050, -1, allowed)?.let { NeuralSpectrum.mel(it, allowed) }
        } ?: return null
        if (!allowed()) return null
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mel.data), longArrayOf(1, mel.frames.toLong(), 128)).use { tensor ->
            metrics.timed(NeuralStage.BEAT_INFERENCE) {
                cancellation.run { config -> session.run(mapOf(session.inputNames.single() to tensor), config) }
            }.use { result ->
                require(result.size() >= 2)
                val b = (result.get(0) as? OnnxTensor)?.floatBuffer ?: error("Invalid model output")
                val d = (result.get(1) as? OnnxTensor)?.floatBuffer ?: error("Invalid model output")
                require(b.remaining() == mel.frames && d.remaining() == mel.frames)
                val beat = FloatArray(mel.frames); b.get(beat)
                val down = FloatArray(mel.frames); d.get(down)
                require(beat.all { it.isFinite() } && down.all { it.isFinite() })
                return grid(beat, down, window.startMs)
            }
        }
    }

    private fun vocal(session: OrtSession, window: NeuralPcmCapture.Window,
                      allowed: () -> Boolean, metrics: NeuralJobMetrics,
                      workspace: NeuralSpectrum.VocalWorkspace, cancellation: NeuralRunCancellation): FloatArray? {
        val input = metrics.timed(NeuralStage.VOCAL_PREPARE) {
            NeuralSpectrum.vocal(window, workspace, allowed)
        } ?: return null
        if (!allowed()) return null
        val env = OrtEnvironment.getEnvironment()
        val bins = NeuralSpectrum.VocalBins
        val frames = NeuralSpectrum.VocalFrames
        OnnxTensor.createTensor(env, input.buffer, longArrayOf(1, 2, bins.toLong(), frames.toLong())).use { tensor ->
            metrics.timed(NeuralStage.VOCAL_INFERENCE) {
                cancellation.run { config -> session.run(mapOf(session.inputNames.single() to tensor), config) }
            }.use { output ->
                val target = (output.get(0) as? OnnxTensor)?.floatBuffer ?: error("Invalid model output")
                require(target.remaining() == 2 * bins * frames)
                val seconds = ((input.frames - 1) * 1024L / 44100L).toInt()
                if (seconds == 0) return null
                val bucket = Array(seconds) { ArrayList<Float>(45) }
                val lower = ceil(200.0 * 4096 / 44100).toInt()
                val upper = floor(4000.0 * 4096 / 44100).toInt()
                for (frame in 0 until input.frames) {
                    if (frame % 16 == 0 && !allowed()) return null
                    val second = frame * 1024 / 44100
                    if (second >= seconds) break
                    var sum = 0.0; var n = 0
                    for (channel in 0..1) for (bin in lower..upper) {
                        val i = (channel * bins + bin) * frames + frame
                        val mix = input.buffer.get(i)
                        val voice = target.get(i)
                        require(mix.isFinite() && voice.isFinite())
                        if (mix > 1e-6f) { sum += (voice / mix).coerceIn(0f, 1f); n++ }
                    }
                    bucket[second] += if (n > 0) (sum / n).toFloat() else 0f
                }
                // Use a high percentile instead of an average that could conceal a sung syllable.
                return FloatArray(seconds) { index ->
                    val samples = bucket[index].sorted()
                    if (samples.isEmpty()) -1f else samples[(samples.lastIndex * 0.8f).toInt()]
                }
            }
        }
    }

    /** No ORT sessions retained after the job. At most one model resident at a time. */
    fun analyze(context: Context, windows: List<NeuralPcmCapture.Window>,
                complete: Boolean, budget: NeuralThermalPolicy.Budget, stillAllowed: () -> Boolean,
                metrics: NeuralJobMetrics, cancellation: NeuralRunCancellation = NeuralRunCancellation()): NeuralEvidence? {
        if (windows.isEmpty() || !stillAllowed()) return null
        if (!budget.allowed) return null
        metrics.stage(NeuralProgress.LOAD_MODELS)
        val beatFile = NeuralMixModels.workerModel(context, NeuralMixModels.beat) ?: throw NeuralModelUnavailableException()
        val vocalFile = NeuralMixModels.workerModel(context, NeuralMixModels.vocal) ?: throw NeuralModelUnavailableException()
        val env = OrtEnvironment.getEnvironment()
        val grids = arrayOfNulls<BeatGrid>(windows.size)
        val voices = arrayOfNulls<FloatArray>(windows.size)
        try {
            options(budget.threads).use { config ->
                metrics.timed(NeuralStage.BEAT_SESSION) { env.createSession(beatFile.absolutePath, config) }.use { session ->
                    try {
                        for ((index, window) in windows.withIndex()) {
                            if (!stillAllowed()) break
                            grids[index] = beat(session, window, stillAllowed, metrics, cancellation)
                        }
                    } finally { metrics.stage(NeuralProgress.BEAT_CLOSE) }
                }
            }
        } catch (error: Exception) {
            if (stillAllowed()) metrics.modelError = true
            android.util.Log.w("NeuralCrossmix", "Beat inference unavailable", error)
        }
        if (stillAllowed()) {
            try {
                options(budget.threads).use { config ->
                    metrics.timed(NeuralStage.VOCAL_SESSION) { env.createSession(vocalFile.absolutePath, config) }.use { session ->
                        try {
                            val workspace = NeuralSpectrum.VocalWorkspace()
                            for ((index, window) in windows.withIndex()) {
                                if (!stillAllowed()) break
                                voices[index] = vocal(session, window, stillAllowed, metrics, workspace, cancellation)
                            }
                        } finally { metrics.stage(NeuralProgress.VOCAL_CLOSE) }
                    }
                }
            } catch (error: Exception) {
                if (stillAllowed()) metrics.modelError = true
                android.util.Log.w("NeuralCrossmix", "Vocal inference unavailable", error)
            }
        }
        val segments = windows.mapIndexedNotNull { index, window ->
            val grid = grids[index]
            val voice = voices[index]
            if (grid == null && voice == null) null else NeuralSegment(
                startMs = window.startMs, endMs = window.startMs + window.frames * 1000L / window.rate,
                beats = grid?.beats ?: LongArray(0), downbeats = grid?.downbeats ?: LongArray(0),
                bpm = grid?.bpm ?: 0f, confidence = grid?.confidence ?: 0f,
                voice = voice ?: FloatArray(0),
            )
        }
        return segments.takeIf { it.isNotEmpty() }?.let { NeuralEvidence(complete && !metrics.modelError && it.size == windows.size, it) }
    }
}
