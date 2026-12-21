package com.mochyy.mochymusic.crossmix

import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.os.SystemClock

/** Only bounded numerical measurements. No media identity, PCM, URLs or background telemetry. */
internal enum class NeuralStage {
    BEAT_SESSION, BEAT_PREPARE, BEAT_INFERENCE, VOCAL_SESSION, VOCAL_PREPARE, VOCAL_INFERENCE,
}

/** Lives in the isolated process for one request; measures actual worker CPU, not player CPU. */
internal class NeuralJobMetrics {
    private val started = SystemClock.elapsedRealtime()
    private val cpuStarted = Process.getElapsedCpuTime()
    private val pssBefore = pss()
    private val stageMs = LongArray(NeuralStage.entries.size) { -1L }

    fun <T> timed(stage: NeuralStage, block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        try {
            return block()
        } finally {
            val index = stage.ordinal
            stageMs[index] = stageMs[index].coerceAtLeast(0L) +
                (SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)
        }
    }

    fun finish(): Bundle = Bundle().apply {
        putLong("wallMs", (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L))
        putLong("cpuMs", (Process.getElapsedCpuTime() - cpuStarted).coerceAtLeast(0L))
        putLong("pssBeforeKiB", pssBefore)
        putLong("pssAfterKiB", pss())
        NeuralStage.entries.forEach { putLong(it.name, stageMs[it.ordinal]) }
    }

    private fun pss(): Long = runCatching { Debug.getPss() }.getOrDefault(-1L).takeIf { it > 0 } ?: -1L
}

internal data class NeuralJobSample(
    val wallMs: Long?,
    val cpuMs: Long?,
    val pssBeforeKiB: Long?,
    val pssAfterKiB: Long?,
    val stages: Map<NeuralStage, Long?>,
) {
    companion object {
        fun from(bundle: Bundle?): NeuralJobSample? {
            if (bundle == null) return null
            fun read(key: String) = bundle.getLong(key, -1L).takeIf { it >= 0L }
            return NeuralJobSample(read("wallMs"), read("cpuMs"), read("pssBeforeKiB"),
                read("pssAfterKiB"), NeuralStage.entries.associateWith { read(it.name) })
        }
    }
}

internal enum class NeuralJobStatus { READY, SKIPPED, FAILED, CANCELLED }

internal data class NeuralDiagnosticSnapshot(
    val submitted: Long = 0,
    val ready: Long = 0,
    val skipped: Long = 0,
    val failed: Long = 0,
    val cancelled: Long = 0,
    val diskEvidenceHits: Long = 0,
    val cacheCaptureAvoided: Long = 0,
    val lastStatus: NeuralJobStatus? = null,
    val lastBudget: NeuralThermalPolicy.Budget? = null,
    val lastWindows: Int? = null,
    val lastSample: NeuralJobSample? = null,
)

/** Main-process counters since process start; no history, no periodic sampling, no disk IO. */
internal object NeuralDiagnostics {
    private var state = NeuralDiagnosticSnapshot()
    @Synchronized fun snapshot() = state
    @Synchronized fun submitted(budget: NeuralThermalPolicy.Budget, windows: Int) {
        state = state.copy(submitted = state.submitted + 1, lastBudget = budget, lastWindows = windows,
            lastStatus = null, lastSample = null)
    }
    @Synchronized fun diskEvidenceHit() { state = state.copy(diskEvidenceHits = state.diskEvidenceHits + 1) }
    @Synchronized fun cacheCaptureAvoided() { state = state.copy(cacheCaptureAvoided = state.cacheCaptureAvoided + 1) }

    @Synchronized fun finished(status: Int, sample: NeuralJobSample? = null) {
        val updated = when (status) {
            NeuralWire.Success -> state.copy(ready = state.ready + 1, lastStatus = NeuralJobStatus.READY)
            NeuralWire.Skipped -> state.copy(skipped = state.skipped + 1, lastStatus = NeuralJobStatus.SKIPPED)
            NeuralWire.Failed -> state.copy(failed = state.failed + 1, lastStatus = NeuralJobStatus.FAILED)
            else -> state.copy(cancelled = state.cancelled + 1, lastStatus = NeuralJobStatus.CANCELLED)
        }
        // Never reuse a previous successful worker measurement for a cancelled or lost job.
        state = updated.copy(lastSample = sample)
    }
}
