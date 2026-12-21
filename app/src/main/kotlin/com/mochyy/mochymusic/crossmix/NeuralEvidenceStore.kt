package com.mochyy.mochymusic.crossmix

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import kotlinx.coroutines.*
import java.io.*
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

/** Optional evidence cache, separate from native analysis so toggling never rewrites native data. */
internal class NeuralEvidenceStore(private val context: Context) {
    private val directory = File(context.cacheDir, "neural-evidence-v1").also { it.mkdirs() }
    private val memory = LruCache<String, NeuralEvidence>(32)
    private val examined = LruCache<String, Boolean>(256)
    private val attempted = LruCache<String, Long>(256)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "mochi-neural-analysis").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val jobs = ConcurrentHashMap<String, Deferred<Unit>>()
    @Volatile private var activeCapture: NeuralPcmCapture? = null

    fun potentiallyUseful(id: String, whole: Boolean): Boolean {
        if (!NeuralMixModels.enabled(context)) return false
        val budget = NeuralMixModels.budget(context)
        if (!budget.allowed) return false
        val cached = memory.get(id)
        if (cached != null && (!whole || !budget.tail || cached.complete)) return false
        if (activeCapture != null || jobs.isNotEmpty()) return false
        val last = attempted.get(token(id, whole)) ?: return true
        return SystemClock.elapsedRealtime() - last > 15 * 60_000L
    }
    private fun token(id: String, whole: Boolean) = "$id|$whole"

    fun needsCacheLoad(id: String): Boolean = NeuralMixModels.enabled(context) &&
        memory.get(id) == null && examined.get(id) != true

    /** Called only on the existing analysis worker. No disk IO from Lyra's main-thread tick. */
    fun load(id: String) {
        if (memory.get(id) != null || examined.get(id) == true) return
        val value = read(id)
        if (value != null) {
            memory.put(id, value)
            NeuralDiagnostics.diskEvidenceHit()
        } else examined.put(id, true)
    }

    @Synchronized fun capture(id: String, whole: Boolean): NeuralPcmCapture? {
        if (!potentiallyUseful(id, whole)) {
            val cached = memory.get(id)
            if (cached != null && (!whole || cached.complete || !NeuralMixModels.budget(context).tail))
                NeuralDiagnostics.cacheCaptureAvoided()
            return null
        }
        val budget = NeuralMixModels.budget(context)
        if (!budget.allowed) return null
        attempted.put(token(id, whole), SystemClock.elapsedRealtime())
        return NeuralPcmCapture(budget.windowSeconds, whole && budget.tail).also { activeCapture = it }
    }

    @Synchronized fun releaseCapture(capture: NeuralPcmCapture) {
        if (activeCapture === capture) activeCapture = null
    }

    @Synchronized fun submit(id: String, windows: List<NeuralPcmCapture.Window>, complete: Boolean) {
        if (windows.isEmpty() || !NeuralMixModels.enabled(context) || jobs.isNotEmpty()) return
        val ceiling = NeuralMixModels.budget(context)
        val budget = NeuralThermalPolicy.requestFor(windows) ?: return
        if (!ceiling.covers(budget)) return
        val task = scope.async<Unit>(start = CoroutineStart.LAZY) {
            val owner = currentCoroutineContext()[Job]
            fun allowed() = owner?.isActive == true && NeuralMixModels.enabled(context) &&
                NeuralMixModels.budget(context).covers(budget)
            try {
                val result = when (val outcome = NeuralProcessClient.analyze(context, windows, complete, budget, ::allowed)) {
                    is NeuralProcessClient.Outcome.Ready -> outcome.evidence
                    NeuralProcessClient.Outcome.Skipped -> null
                    NeuralProcessClient.Outcome.Failed -> {
                        NeuralMixModels.suspendAfterWorkerFailure(context)
                        null
                    }
                }
                if (result != null && allowed()) {
                    val old = memory.get(id)
                    // Don't replace a complete analysis with just a partial head.
                    if (old?.complete != true || result.complete) {
                        write(id, result)
                        memory.put(id, result)
                        examined.remove(id)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                android.util.Log.w("NeuralCrossmix", "Optional analysis failed", error)
            } catch (error: LinkageError) {
                android.util.Log.w("NeuralCrossmix", "ONNX runtime unavailable", error)
            } catch (error: OutOfMemoryError) {
                // Drop optional evidence, never take down the player for an inference.
                memory.evictAll()
                android.util.Log.w("NeuralCrossmix", "Optional analysis memory limit", error)
            } finally {
                jobs[id]?.let { if (it === owner) jobs.remove(id, it) }
            }
        }
        val old = jobs.putIfAbsent(id, task)
        if (old == null) task.start() else task.cancel()
    }

    /** Wait a small bounded time only; slow inference never holds the playback transition. */
    suspend fun settle(id: String) {
        jobs[id]?.let { job -> withTimeoutOrNull(250L) { job.join() } }
    }

    fun current(id: String): NeuralEvidence? =
        if (NeuralMixModels.enabled(context)) memory.get(id) else null

    fun release() {
        scope.cancel()
        worker.close()
        memory.evictAll()
    }
    fun trimMemory() {
        memory.trimToSize(8)
    }

    private fun file(id: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        return File(directory, digest.joinToString("") { "%02x".format(it.toInt() and 255) })
    }

    private fun read(id: String): NeuralEvidence? = NeuralWire.readEvidence(file(id))

    private fun write(id: String, value: NeuralEvidence) = runCatching {
        val target = file(id)
        val temp = File(directory, target.name + ".tmp")
        try {
            NeuralWire.writeEvidence(temp, value)
            require(temp.renameTo(target))
            val files = directory.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: emptyArray()
            if (files.size > 500) files.sortedBy { it.lastModified() }.take(files.size - 450).forEach { it.delete() }
        } finally {
            temp.delete()
        }
    }
}
