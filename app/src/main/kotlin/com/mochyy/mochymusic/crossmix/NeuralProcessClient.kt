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
            NeuralDiagnostics.finished(NeuralWire.Skipped)
            return Outcome.Skipped
        }
        var status = NeuralWire.Failed
        var sample: NeuralJobSample? = null
        val token = UUID.randomUUID().toString()
        val input = NeuralWire.request(context, token)
        val output = NeuralWire.response(context, token)
        try {
            NeuralWire.cleanOld(context)
            NeuralWire.writeRequest(input, NeuralWire.Work(windows, complete, budget))
            val code = withContext(Dispatchers.Main.immediate) {
                val reply = CompletableDeferred<Int>()
                val handler = Handler(Looper.getMainLooper()) { message ->
                    if (message.what == NeuralWire.Reply && message.data.getString("token") == token) {
                        sample = NeuralJobSample.from(message.data.getBundle("metrics"))
                        reply.complete(message.arg1)
                    }
                    true
                }
                val receiver = Messenger(handler)
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        if (!reply.isActive) return
                        try {
                            Messenger(binder).send(Message.obtain(null, NeuralWire.Request).apply {
                                replyTo = receiver
                                data = Bundle().apply { putString("token", token) }
                            })
                        } catch (error: Exception) { reply.complete(NeuralWire.Failed) }
                    }
                    override fun onServiceDisconnected(name: ComponentName) { reply.complete(NeuralWire.Failed) }
                    override fun onBindingDied(name: ComponentName) { reply.complete(NeuralWire.Failed) }
                    override fun onNullBinding(name: ComponentName) { reply.complete(NeuralWire.Failed) }
                }
                try {
                    val bound = context.bindService(Intent(context, NeuralWorkerService::class.java), connection,
                        Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND or Context.BIND_WAIVE_PRIORITY)
                    if (!bound) NeuralWire.Failed else
                        withContext(Dispatchers.IO) {
                            withTimeoutOrNull(75_000L) {
                                while (allowed()) {
                                    val result = withTimeoutOrNull(250L) { reply.await() }
                                    if (result != null) return@withTimeoutOrNull result
                                }
                                NeuralWire.Skipped
                            } ?: NeuralWire.Failed
                        }
                } finally {
                    reply.cancel()
                    runCatching { context.unbindService(connection) }
                    handler.removeCallbacksAndMessages(null)
                }
            }
            if (!allowed()) {
                status = NeuralWire.Skipped
                return Outcome.Skipped
            }
            val outcome = when (code) {
                NeuralWire.Success -> NeuralWire.readEvidence(output)?.let { Outcome.Ready(it) } ?: Outcome.Failed
                NeuralWire.Skipped -> Outcome.Skipped
                else -> Outcome.Failed
            }
            status = when (outcome) {
                is Outcome.Ready -> NeuralWire.Success
                Outcome.Skipped -> NeuralWire.Skipped
                Outcome.Failed -> NeuralWire.Failed
            }
            return outcome
        } catch (cancel: CancellationException) {
            status = -1
            throw cancel
        } catch (error: Exception) {
            return Outcome.Failed
        } finally {
            NeuralDiagnostics.finished(status, sample)
            input.delete()
            output.delete()
        }
    }
}
