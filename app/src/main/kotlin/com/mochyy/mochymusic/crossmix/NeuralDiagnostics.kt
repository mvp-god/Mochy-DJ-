package com.mochyy.mochymusic.crossmix

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.os.SystemClock

/** Only bounded numerical measurements. No media identity, PCM, URLs or background telemetry. */
internal enum class NeuralStage {
    BEAT_SESSION, BEAT_PREPARE, BEAT_INFERENCE, VOCAL_SESSION, VOCAL_PREPARE, VOCAL_INFERENCE,
}

/** Closed protocol: distinguish normal preemption from genuine worker/transport failures. */
internal enum class NeuralJobCause(val status: NeuralJobStatus, val workerReply: Boolean = false) {
    READY(NeuralJobStatus.READY, true),
    PARTIAL_MODEL_ERROR(NeuralJobStatus.READY, true),
    POLICY(NeuralJobStatus.SKIPPED, true),
    NO_EVIDENCE(NeuralJobStatus.SKIPPED, true),
    MODEL_UNAVAILABLE(NeuralJobStatus.FAILED, true),
    MODEL_ERROR(NeuralJobStatus.FAILED, true),
    WORKER_ERROR(NeuralJobStatus.FAILED, true),
    WORKER_BUSY(NeuralJobStatus.FAILED, true),
    BIND_FAILED(NeuralJobStatus.FAILED),
    SEND_FAILED(NeuralJobStatus.FAILED),
    DISCONNECTED(NeuralJobStatus.FAILED),
    BINDING_DIED(NeuralJobStatus.FAILED),
    NULL_BINDING(NeuralJobStatus.FAILED),
    TIMEOUT(NeuralJobStatus.FAILED),
    IPC_ERROR(NeuralJobStatus.FAILED),
    BAD_RESPONSE(NeuralJobStatus.FAILED),
    CANCELLED(NeuralJobStatus.CANCELLED);

    companion object {
        fun decodeWorker(code: Int): NeuralJobCause =
            entries.getOrNull(code)?.takeIf { it.workerReply } ?: BAD_RESPONSE
    }
}

/** Only fixed enums, never media or user metadata. Summary survives a native process exit. */
internal enum class NeuralProgress {
    READ_REQUEST, LOAD_MODELS, BEAT_SESSION, BEAT_PREPARE, BEAT_INFERENCE, BEAT_CLOSE,
    VOCAL_SESSION, VOCAL_PREPARE, VOCAL_INFERENCE, VOCAL_CLOSE, WRITE_RESULT, TEARDOWN;
}

internal object NeuralExitMarker {
    fun encode(stage: NeuralProgress): ByteArray = byteArrayOf(0x48, 0x51, 1, stage.ordinal.toByte())
    fun decode(bytes: ByteArray?): NeuralProgress? =
        if (bytes?.size == 4 && bytes[0] == 0x48.toByte() && bytes[1] == 0x51.toByte() && bytes[2] == 1.toByte())
            NeuralProgress.entries.getOrNull(bytes[3].toInt()) else null

    fun update(context: Context, stage: NeuralProgress) {
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            context.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(encode(stage))
        } // Android may throttle these best-effort stage updates.
    }

    fun age(now: Long, exit: Long): Long? = if (exit > 0L && now >= exit) now - exit else null
    fun matches(pid: Int, exit: Long, job: NeuralDiagnosticSnapshot): Boolean =
        pid > 0 && pid == job.workerPid && job.startedAtMillis?.let { exit >= it } == true &&
            job.finishedAtMillis?.let { exit <= it + 2_000L } == true
}

/** Lives in the isolated process for one request; measures actual worker CPU, not player CPU. */
internal class NeuralJobMetrics(private val progress: (NeuralProgress) -> Unit = {}) {
    var modelError = false
    fun stage(stage: NeuralProgress) = progress(stage)
    private val started = SystemClock.elapsedRealtime()
    private val cpuStarted = Process.getElapsedCpuTime()
    private val pssBefore = pss()
    private val stageMs = LongArray(NeuralStage.entries.size) { -1L }

    fun <T> timed(stage: NeuralStage, block: () -> T): T {
        this.stage(NeuralProgress.valueOf(stage.name))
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
    val lastCause: NeuralJobCause? = null,
    val lastProgress: NeuralProgress? = null,
    // Internal correlation only. Do not export raw PID or timestamps.
    val workerPid: Int? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
)

/** Main-process counters since process start; no history, no periodic sampling, no disk IO. */
internal object NeuralDiagnostics {
    private var state = NeuralDiagnosticSnapshot()
    @Synchronized fun snapshot() = state
    @Synchronized fun submitted(budget: NeuralThermalPolicy.Budget, windows: Int) {
        state = state.copy(submitted = state.submitted + 1, lastBudget = budget, lastWindows = windows,
            lastStatus = null, lastSample = null, lastCause = null, lastProgress = null,
            workerPid = null, startedAtMillis = System.currentTimeMillis(), finishedAtMillis = null)
    }
    @Synchronized fun diskEvidenceHit() { state = state.copy(diskEvidenceHits = state.diskEvidenceHits + 1) }
    @Synchronized fun cacheCaptureAvoided() { state = state.copy(cacheCaptureAvoided = state.cacheCaptureAvoided + 1) }

    @Synchronized fun progress(stage: NeuralProgress, pid: Int) {
        if (pid > 0) state = state.copy(lastProgress = stage, workerPid = pid)
    }

    // Preserve older internal counter call sites; new IPC always uses typed causes.
    fun finished(status: Int, sample: NeuralJobSample? = null) = finished(when (status) {
        NeuralWire.Success -> NeuralJobCause.READY
        NeuralWire.Skipped -> NeuralJobCause.POLICY
        NeuralWire.Failed -> NeuralJobCause.WORKER_ERROR
        else -> NeuralJobCause.CANCELLED
    }, sample)

    @Synchronized fun finished(cause: NeuralJobCause, sample: NeuralJobSample? = null) {
        val updated = when (cause.status) {
            NeuralJobStatus.READY -> state.copy(ready = state.ready + 1)
            NeuralJobStatus.SKIPPED -> state.copy(skipped = state.skipped + 1)
            NeuralJobStatus.FAILED -> state.copy(failed = state.failed + 1)
            NeuralJobStatus.CANCELLED -> state.copy(cancelled = state.cancelled + 1)
        }
        // Never reuse a previous successful worker measurement for a cancelled or lost job.
        state = updated.copy(lastStatus = cause.status, lastCause = cause, lastSample = sample,
            finishedAtMillis = System.currentTimeMillis())
    }
}
