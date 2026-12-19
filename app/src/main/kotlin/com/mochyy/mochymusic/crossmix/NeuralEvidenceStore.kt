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

    fun potentiallyUseful(id: String, whole: Boolean): Boolean {
        if (!NeuralMixModels.enabled(context) || !NeuralMixModels.budget(context).allowed) return false
        val cached = memory.get(id)
        if (cached != null && (!whole || cached.complete)) return false
        if (jobs.containsKey(id) || jobs.size >= 2) return false
        val last = attempted.get(token(id, whole)) ?: return true
        return SystemClock.elapsedRealtime() - last > 15 * 60_000L
    }
    private fun token(id: String, whole: Boolean) = "$id|$whole"

    /** Called only on the existing analysis worker. No disk IO from Lyra's main-thread tick. */
    fun load(id: String) {
        if (memory.get(id) != null || examined.get(id) == true) return
        val value = read(id)
        if (value != null) memory.put(id, value) else examined.put(id, true)
    }

    fun capture(id: String, whole: Boolean): NeuralPcmCapture? {
        if (!potentiallyUseful(id, whole)) return null
        val budget = NeuralMixModels.budget(context)
        if (!budget.allowed) return null
        attempted.put(token(id, whole), SystemClock.elapsedRealtime())
        return NeuralPcmCapture(budget.windowSeconds, whole && budget.tail)
    }

    fun submit(id: String, windows: List<NeuralPcmCapture.Window>, complete: Boolean) {
        if (windows.isEmpty() || !NeuralMixModels.enabled(context) || jobs.size >= 2) return
        val task = scope.async<Unit>(start = CoroutineStart.LAZY) {
            val owner = currentCoroutineContext()[Job]
            fun allowed() = owner?.isActive == true && NeuralMixModels.enabled(context) &&
                NeuralMixModels.budget(context).allowed
            try {
                val result = NeuralInference.analyze(context, windows, complete, ::allowed)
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
                jobs.computeIfPresent(id) { _, current -> if (current === owner) null else current }
            }
        }
        val old = jobs.putIfAbsent(id, task)
        if (old == null) task.start() else task.cancel()
    }

    /** Wait a small bounded time only; slow inference never holds the playback transition. */
    suspend fun settle(id: String) {
        jobs[id]?.let { job -> withTimeoutOrNull(1500L) { job.join() } }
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

    private fun read(id: String): NeuralEvidence? = runCatching {
        val file = file(id)
        if (!file.isFile || file.length() !in 1L..65536L) return null
        DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
            require(input.readInt() == 1)
            val complete = input.readBoolean()
            val count = input.readInt()
            require(count in 1..2)
            fun longs(): LongArray {
                val n = input.readInt()
                require(n in 0..200)
                return LongArray(n) { input.readLong() }
            }
            NeuralEvidence(complete, List(count) {
                val start = input.readLong()
                val end = input.readLong()
                require(start >= 0 && end > start && end - start <= 19_000L)
                val beats = longs()
                val downs = longs()
                val bpm = input.readFloat()
                val confidence = input.readFloat()
                val n = input.readInt()
                require(n in 0..20)
                val voice = FloatArray(n) { input.readFloat() }
                require(bpm.isFinite() && confidence in 0f..1f && voice.all { it.isFinite() && it in -1f..1f })
                NeuralSegment(start, end, beats, downs, bpm, confidence, voice)
            })
        }
    }.getOrNull()

    private fun write(id: String, value: NeuralEvidence) = runCatching {
        val target = file(id)
        val temp = File(directory, target.name + ".tmp")
        try {
            DataOutputStream(BufferedOutputStream(temp.outputStream())).use { output ->
                output.writeInt(1)
                output.writeBoolean(value.complete)
                output.writeInt(value.segments.size)
                for (s in value.segments) {
                    output.writeLong(s.startMs)
                    output.writeLong(s.endMs)
                    output.writeInt(s.beats.size)
                    s.beats.forEach(output::writeLong)
                    output.writeInt(s.downbeats.size)
                    s.downbeats.forEach(output::writeLong)
                    output.writeFloat(s.bpm)
                    output.writeFloat(s.confidence)
                    output.writeInt(s.voice.size)
                    s.voice.forEach(output::writeFloat)
                }
            }
            require(temp.renameTo(target))
            val files = directory.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: emptyArray()
            if (files.size > 500) files.sortedBy { it.lastModified() }.take(files.size - 450).forEach { it.delete() }
        } finally {
            temp.delete()
        }
    }
}
