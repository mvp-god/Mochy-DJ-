package com.mochyy.mochymusic.crossmix

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.*
import kotlinx.coroutines.*
import java.util.UUID

internal object NeuralProcessClient {
    sealed interface Outcome {
        data class Ready(val evidence: NeuralEvidence) : Outcome
        data object Skipped : Outcome
        data object Failed : Outcome
    }

    suspend fun analyze(context: Context, windows: List<NeuralPcmCapture.Window>, complete: Boolean,
                        budget: NeuralThermalPolicy.Budget, allowed: () -> Boolean): Outcome {
        NeuralDiagnostics.submitted(budget, windows.size)
        if (!allowed() || !budget.allowed) {
            NeuralDiagnostics.finished(NeuralJobCause.POLICY)
            return Outcome.Skipped
        }
        var cause = NeuralJobCause.IPC_ERROR
        var sample: NeuralJobSample? = null
        val token = UUID.randomUUID().toString()
        val input = NeuralWire.request(context, token)
        val output = NeuralWire.response(context, token)
        try {
            NeuralWire.cleanOld(context)
            NeuralWire.writeRequest(input, NeuralWire.Work(windows, complete, budget))
            cause = withContext(Dispatchers.Main.immediate) {
                val reply = CompletableDeferred<NeuralJobCause>()
                val handler = Handler(Looper.getMainLooper()) { message ->
                    if (message.data.getString("token") == token) {
                        when (message.what) {
                            NeuralWire.Progress -> if (reply.isActive) {
                                NeuralProgress.entries.getOrNull(message.arg1)?.let {
                                    NeuralDiagnostics.progress(it, message.arg2)
                                }
                            }
                            NeuralWire.Reply -> if (reply.isActive) {
                                sample = NeuralJobSample.from(message.data.getBundle("metrics"))
                                reply.complete(NeuralJobCause.decodeWorker(message.arg1))
                            }
                        }
                    }
                    true
                }
                val receiver = Messenger(handler)
                var sender: Messenger? = null
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        if (!reply.isActive) return
                        try {
                            val remote = Messenger(binder)
                            remote.send(Message.obtain(null, NeuralWire.Request).apply {
                                replyTo = receiver
                                data = Bundle().apply { putString("token", token) }
                            })
                            sender = remote
                        } catch (error: Exception) { reply.complete(NeuralJobCause.SEND_FAILED) }
                    }
                    override fun onServiceDisconnected(name: ComponentName) { reply.complete(NeuralJobCause.DISCONNECTED) }
                    override fun onBindingDied(name: ComponentName) { reply.complete(NeuralJobCause.BINDING_DIED) }
                    override fun onNullBinding(name: ComponentName) { reply.complete(NeuralJobCause.NULL_BINDING) }
                }
                try {
                    val bound = context.bindService(Intent(context, NeuralWorkerService::class.java), connection,
                        Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND or Context.BIND_WAIVE_PRIORITY)
                    if (!bound) NeuralJobCause.BIND_FAILED else
                        withContext(Dispatchers.IO) {
                            withTimeoutOrNull(75_000L) {
                                while (allowed()) {
                                    val result = withTimeoutOrNull(250L) { reply.await() }
                                    if (result != null) return@withTimeoutOrNull result
                                }
                                // Prefer terminal evidence already received to a later policy change.
                                if (reply.isCompleted) reply.await() else NeuralJobCause.POLICY
                            } ?: NeuralJobCause.TIMEOUT
                        }
                } finally {
                    // Cooperative stop first, without blocking the main thread or extending inference
                    // indefinitely. Unbind still reclaims the optional process when ORT cannot stop.
                    withContext(NonCancellable) {
                        if (reply.isActive && sender != null) {
                            runCatching {
                                sender?.send(Message.obtain(null, NeuralWire.Cancel).apply {
                                    data = Bundle().apply { putString("token", token) }
                                })
                            }
                            withTimeoutOrNull(500L) { reply.await() }
                        }
                        reply.cancel()
                        runCatching { context.unbindService(connection) }
                        handler.removeCallbacksAndMessages(null)
                    }
                }
            }
            // Model removal/disable can race the worker's file check; this isn't a crash.
            if (cause == NeuralJobCause.MODEL_UNAVAILABLE && !allowed()) cause = NeuralJobCause.POLICY
            if (cause.status == NeuralJobStatus.READY) {
                // No stale evidence may be published if the budget disappeared during the job.
                if (!allowed()) {
                    cause = NeuralJobCause.POLICY
                    return Outcome.Skipped
                }
                val evidence = NeuralWire.readEvidence(output)
                if (evidence == null) {
                    cause = NeuralJobCause.BAD_RESPONSE
                    return Outcome.Failed
                }
                return Outcome.Ready(evidence)
            }
            return if (cause.status == NeuralJobStatus.SKIPPED) Outcome.Skipped else Outcome.Failed
        } catch (cancel: CancellationException) {
            cause = NeuralJobCause.CANCELLED
            throw cancel
        } catch (error: Exception) {
            cause = NeuralJobCause.IPC_ERROR
            return Outcome.Failed
        } finally {
            NeuralDiagnostics.finished(cause, sample)
            input.delete()
            output.delete()
        }
    }
}
