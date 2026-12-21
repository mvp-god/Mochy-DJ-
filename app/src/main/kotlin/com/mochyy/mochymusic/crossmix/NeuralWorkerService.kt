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
    @Volatile private var cancelled = false
    private val handler = Handler(Looper.getMainLooper()) { message ->
        if (message.what != NeuralWire.Request) return@Handler false
        val reply = message.replyTo ?: return@Handler true
        val token = message.data.getString("token") ?: return@Handler true
        if (!active.compareAndSet(false, true)) {
            respond(reply, token, NeuralWire.Failed)
            return@Handler true
        }
        executor.execute {
            var status = NeuralWire.Failed
            var metrics: NeuralJobMetrics? = null
            try {
                check(NeuralWire.workerProcess(this)) { "Neural worker must run outside playback" }
                val measurement = NeuralJobMetrics().also { metrics = it }
                val work = NeuralWire.readRequest(NeuralWire.request(this, token))
                val allowed = { !cancelled && !Thread.currentThread().isInterrupted &&
                    NeuralMixModels.workerResourcesAllowed(this, work.budget) }
                if (!allowed()) {
                    status = NeuralWire.Skipped
                } else {
                    val result = NeuralInference.analyze(this, work.windows, work.complete, work.budget, allowed, measurement)
                    if (!allowed()) status = NeuralWire.Skipped
                    else if (result != null) {
                        NeuralWire.writeEvidence(NeuralWire.response(this, token), result)
                        status = NeuralWire.Success
                    } else status = NeuralWire.Skipped
                }
            } catch (error: Throwable) {
                android.util.Log.w("NeuralWorker", "Optional inference stopped: " + error.javaClass.simpleName)
            } finally {
                active.set(false)
                respond(reply, token, status, runCatching { metrics?.finish() }.getOrNull())
            }
        }
        true
    }
    override fun onBind(intent: Intent): IBinder = Messenger(handler).binder
    private fun respond(reply: Messenger, token: String, status: Int, metrics: Bundle? = null) {
        runCatching {
            reply.send(Message.obtain(null, NeuralWire.Reply, status, 0).apply {
                data = Bundle().apply {
                    putString("token", token)
                    metrics?.let { putBundle("metrics", it) }
                }
            })
        }
    }
    override fun onDestroy() {
        cancelled = true
        executor.shutdownNow()
        super.onDestroy()
        // A one-shot optional process: reclaim ONNX native arena even if a call cannot
        // be interrupted. Never terminate the playback process.
        if (NeuralWire.workerProcess(this)) Process.killProcess(Process.myPid())
    }
}
