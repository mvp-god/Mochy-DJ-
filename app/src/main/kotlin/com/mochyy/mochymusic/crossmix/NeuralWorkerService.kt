package com.mochyy.mochymusic.crossmix

import android.app.Service
import android.content.Intent
import android.os.*
import android.os.Process
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Native ONNX calls never execute inside the music/player process. */
class NeuralWorkerService : Service() {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "neural-isolated")
    }
    private val active = AtomicBoolean(false)
    private val cancellation = NeuralRunCancellation()
    private var activeToken: String? = null
    private val handler = Handler(Looper.getMainLooper()) { message ->
        val token = message.data.getString("token") ?: return@Handler true
        if (message.what == NeuralWire.Cancel) {
            if (token == activeToken && active.get()) cancellation.cancel()
            return@Handler true
        }
        if (message.what != NeuralWire.Request) return@Handler false
        val reply = message.replyTo ?: return@Handler true
        if (!active.compareAndSet(false, true)) {
            respond(reply, token, NeuralJobCause.WORKER_BUSY)
            return@Handler true
        }
        activeToken = token
        executor.execute {
            var cause = NeuralJobCause.WORKER_ERROR
            var metrics: NeuralJobMetrics? = null
            try {
                check(NeuralWire.workerProcess(this)) { "Neural worker must run outside playback" }
                val measurement = NeuralJobMetrics { stage ->
                    NeuralExitMarker.update(this, stage)
                    runCatching {
                        reply.send(Message.obtain(null, NeuralWire.Progress, stage.ordinal, Process.myPid()).apply {
                            data = Bundle().apply { putString("token", token) }
                        })
                    }
                }.also { metrics = it }
                measurement.stage(NeuralProgress.READ_REQUEST)
                val work = NeuralWire.readRequest(NeuralWire.request(this, token))
                val allowed = { !cancellation.cancelled && !Thread.currentThread().isInterrupted &&
                    NeuralMixModels.workerResourcesAllowed(this, work.budget) }
                if (!allowed()) {
                    cause = NeuralJobCause.POLICY
                } else {
                    val result = NeuralInference.analyze(this, work.windows, work.complete, work.budget,
                        allowed, measurement, cancellation)
                    if (!allowed()) cause = NeuralJobCause.POLICY
                    else if (result != null) {
                        measurement.stage(NeuralProgress.WRITE_RESULT)
                        NeuralWire.writeEvidence(NeuralWire.response(this, token), result)
                        cause = if (measurement.modelError) NeuralJobCause.PARTIAL_MODEL_ERROR else NeuralJobCause.READY
                    } else cause = if (measurement.modelError) NeuralJobCause.MODEL_ERROR else NeuralJobCause.NO_EVIDENCE
                }
            } catch (error: Throwable) {
                cause = when {
                    cancellation.cancelled -> NeuralJobCause.POLICY
                    error is NeuralModelUnavailableException -> NeuralJobCause.MODEL_UNAVAILABLE
                    else -> NeuralJobCause.WORKER_ERROR
                }
                android.util.Log.w("NeuralWorker", "Optional inference stopped: " + error.javaClass.simpleName)
            } finally {
                active.set(false)
                respond(reply, token, cause, runCatching { metrics?.finish() }.getOrNull())
            }
        }
        true
    }
    override fun onBind(intent: Intent): IBinder = Messenger(handler).binder
    private fun respond(reply: Messenger, token: String, cause: NeuralJobCause, metrics: Bundle? = null) {
        runCatching {
            reply.send(Message.obtain(null, NeuralWire.Reply, cause.ordinal, 0).apply {
                data = Bundle().apply {
                    putString("token", token)
                    metrics?.let { putBundle("metrics", it) }
                }
            })
        }
    }
    override fun onDestroy() {
        cancellation.cancel()
        executor.shutdownNow()
        super.onDestroy()
        // A one-shot optional process: reclaim ONNX native arena even if a call cannot
        // be interrupted. Never terminate the playback process.
        if (NeuralWire.workerProcess(this)) {
            NeuralExitMarker.update(this, NeuralProgress.TEARDOWN)
            Process.killProcess(Process.myPid())
        }
    }
}
