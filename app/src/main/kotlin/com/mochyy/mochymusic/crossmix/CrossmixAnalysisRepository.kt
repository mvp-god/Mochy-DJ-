package com.mochyy.mochymusic.crossmix

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.mochyy.mochymusic.playback.audio.StreamPcmDecoder
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** One native evidence pipeline for automatic crossmix, Mix It editor and Lyra. */
@UnstableApi
@OptIn(ExperimentalCoroutinesApi::class)
class CrossmixAnalysisRepository(
    private val context: Context,
    private val dataSourceFactory: () -> DataSource.Factory,
) {
    private val memory = android.util.LruCache<String, NativeAnalysisCacheCodec.Stored>(16)
    private val bpmCache = android.util.LruCache<String, Int>(2048)
    private val failures = android.util.LruCache<String, String>(64)
    private val requests = NativeAnalysisRequests<Pending>(4)
    private val retryGate = NativeAnalysisRetryGate()
    private val cacheDir = File(context.cacheDir, "crossmix-analysis-v2").also { it.mkdirs() }

    // A single worker for decoded PCM, with a shared slot also used by the explicitly opened audio report.
    private val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "crossmix-analysis").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val decodeSlot = Mutex()

    private class Pending(val job: Deferred<TrackAnalysis?>, val partial: MutableStateFlow<TrackAnalysis?>)
    private class BudgetStopped : Exception("optional analysis paused by playback budget")
    private class Progress {
        @Volatile var decodedUs = 0L
        var lastPreviewAt = 0L
    }
    private data class Identity(val mediaId: String, val source: String, val uri: Uri, val cacheKey: String)

    private fun identity(item: MediaItem): Identity? {
        val config = item.localConfiguration ?: return null
        val mediaId = item.mediaId.ifBlank { config.uri.toString() }
        val key = config.customCacheKey?.takeIf { it.isNotBlank() } ?: mediaId
        return Identity(mediaId, NativeAnalysisPolicy.sourceFingerprint(mediaId, config.customCacheKey, config.uri.toString()), config.uri, key)
    }

    internal suspend fun <T> useAnalysisSlot(work: suspend () -> T): T {
        decodeSlot.lock()
        return try { work() } finally { decodeSlot.unlock() }
    }

    fun release() {
        scope.cancel()
        dispatcher.close()
        memory.evictAll()
        bpmCache.evictAll()
    }

    fun trimMemory() {
        memory.trimToSize(4)
        bpmCache.trimToSize(256)
        failures.evictAll()
    }

    /** Read-only in-memory evidence, with matching source. Never touches disk or starts a decode from Lyra. */
    internal fun quietWindow(item: MediaItem, startMs: Long, endMs: Long): Boolean? =
        NativeAnalysisPolicy.quietWindow(cached(item), startMs, endMs)

    suspend fun analyze(item: MediaItem, wholeTrack: Boolean, forEditor: Boolean = false,
                        onPartial: ((TrackAnalysis) -> Unit)? = null): TrackAnalysis? {
        // Experimental catalog streams are direct playback only: no secondary analysis fetch.
        if (com.mochyy.mochymusic.module.ExperimentalAudioSources.isMediaId(item.mediaId)) return null
        val id = identity(item) ?: return null
        val requestKey = "${id.mediaId}|${id.source}"
        // A whole request can join an already running head without opening another decoder.
        // If it arrived after that job started and still needs more coverage, permit one sequential promotion.
        repeat(2) {
            cached(item)?.takeIf { NativeAnalysisPolicy.usable(it, wholeTrack) }?.let {
                QoreNativeAnalysisDiagnostics.cacheHit(false); return it
            }
            val lease = requests.acquire(requestKey, wholeTrack, forEditor) { demand ->
                val partial = MutableStateFlow<TrackAnalysis?>(null)
                val job = scope.async(start = CoroutineStart.LAZY) {
                    try {
                        // Includes time spent waiting for a currently open manual audio report or another song.
                        withTimeoutOrNull(if (demand.forEditor) EditorTimeoutMs else 60_000L) {
                            useAnalysisSlot {
                                val whole = demand.wholeTrack
                                val editor = demand.forEditor
                                demand.executedWhole = whole
                                demand.executedEditor = editor
                                val cached = getDiskOrMemory(id)
                                if (NativeAnalysisPolicy.usable(cached, whole)) {
                                    failures.remove(id.mediaId)
                                    return@useAnalysisSlot cached
                                }
                                if (!PlaybackWorkBudget.nativeAnalysisAllowed(context, editor)) {
                                    QoreNativeAnalysisDiagnostics.policySkip()
                                    return@useAnalysisSlot null
                                }
                                // Cache and manual editor requests bypass a brief cooldown.
                                // Repeated planning after a cancellation cannot immediately reopen
                                // the same native source and spend that CPU/network work again.
                                if (!retryGate.allows(requestKey, android.os.SystemClock.elapsedRealtime(), editor)) {
                                    QoreNativeAnalysisDiagnostics.retrySkip()
                                    return@useAnalysisSlot null
                                }
                                val progress = Progress()
                                val timeout = when { editor -> EditorTimeoutMs; whole -> 60_000L; else -> 40_000L }
                                val result = withTimeoutOrNull(timeout) {
                                    val started = android.os.SystemClock.elapsedRealtime()
                                    QoreNativeAnalysisDiagnostics.begin()
                                    var success = false
                                    try {
                                        priority(editor)
                                        decodeAndAnalyze(id.uri, id.cacheKey, whole, progress, partial, demand)
                                            .also { success = true }
                                    } finally {
                                        priority(false)
                                        val ended = android.os.SystemClock.elapsedRealtime()
                                        if (success) retryGate.completed(requestKey)
                                        else retryGate.interrupted(requestKey, ended)
                                        QoreNativeAnalysisDiagnostics.end(ended - started, success)
                                    }
                                }
                                if (result != null) {
                                    currentCoroutineContext().ensureActive()
                                    failures.remove(id.mediaId)
                                    keep(id, result)
                                } else failures.put(id.mediaId, "analysis timeout after ${timeout / 1_000L}s")
                                result
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: BudgetStopped) {
                        QoreNativeAnalysisDiagnostics.policySkip()
                        null
                    } catch (error: Exception) {
                        failures.put(id.mediaId, error.message ?: error.javaClass.simpleName)
                        null
                    } finally {
                        requests.finished(requestKey, demand)
                    }
                }
                Pending(job, partial)
            } ?: run {
                QoreNativeAnalysisDiagnostics.queueDrop()
                return null
            }
            if (lease.joined) QoreNativeAnalysisDiagnostics.joined()
            val result = try {
                // Caller deadline includes time queued on the single executor, before the job starts.
                withTimeoutOrNull(if (forEditor) EditorTimeoutMs else 60_000L) {
                    lease.work.job.start()
                    if (onPartial == null) lease.work.job.await()
                    else coroutineScope {
                        val watch = launch { lease.work.partial.collect { it?.let(onPartial) } }
                        try { lease.work.job.await() } finally { watch.cancel() }
                    }
                }
            } catch (cancel: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } finally {
                requests.release(lease)?.job?.cancel()
            }
            if (NativeAnalysisPolicy.usable(result, wholeTrack)) return result
            val promotion = (wholeTrack && lease.demand.executedWhole == false) ||
                (forEditor && lease.demand.executedEditor == false)
            if (!promotion) return result
        }
        return null
    }

    private fun priority(editor: Boolean) {
        runCatching { android.os.Process.setThreadPriority(if (editor) EditorPriority else android.os.Process.THREAD_PRIORITY_BACKGROUND) }
    }

    /** The explicit audio analysis sheet may offer full results of the same source. */
    fun keep(item: MediaItem, analysis: TrackAnalysis) {
        identity(item)?.let { keep(it, analysis.copy(peakRms = FloatArray(0))) }
    }

    private fun keep(id: Identity, analysis: TrackAnalysis) {
        val current = memory.get(id.mediaId)?.takeIf { it.source == id.source }?.analysis
            ?: NativeAnalysisCacheCodec.read(cacheFile(id.mediaId), id.source)?.analysis
        if (NativeAnalysisPolicy.preferExisting(current, analysis)) return
        memory.put(id.mediaId, NativeAnalysisCacheCodec.Stored(id.source, analysis))
        bpmCache.put(id.mediaId, reliableBpmOf(analysis) ?: NoBpm)
        write(id, analysis)
    }

    /** UI-only latest local record. Playback must use the source-aware overloads. */
    fun cached(mediaId: String): TrackAnalysis? = memory.get(mediaId)?.analysis
    fun cached(item: MediaItem): TrackAnalysis? = identity(item)?.let { id ->
        memory.get(id.mediaId)?.takeIf { it.source == id.source }?.analysis
    }

    fun cachedFromDisk(mediaId: String): TrackAnalysis? =
        cached(mediaId) ?: NativeAnalysisCacheCodec.read(cacheFile(mediaId))?.also {
            memory.put(mediaId, it)
            bpmCache.put(mediaId, reliableBpmOf(it.analysis) ?: NoBpm)
        }?.analysis

    fun cachedFromDisk(item: MediaItem): TrackAnalysis? = identity(item)?.let { getDiskOrMemory(it) }

    private fun getDiskOrMemory(id: Identity): TrackAnalysis? {
        memory.get(id.mediaId)?.takeIf { it.source == id.source }?.analysis?.let {
            // A cached head may be insufficient for a whole request; still useful evidence.
            QoreNativeAnalysisDiagnostics.cacheHit(false)
            return it
        }
        return NativeAnalysisCacheCodec.read(cacheFile(id.mediaId), id.source)?.also {
            QoreNativeAnalysisDiagnostics.cacheHit(true)
            memory.put(id.mediaId, it)
            bpmCache.put(id.mediaId, reliableBpmOf(it.analysis) ?: NoBpm)
        }?.analysis
    }

    fun cachedReliableBpm(mediaId: String): Int? {
        cached(mediaId)?.let {
            val bpm = reliableBpmOf(it)
            bpmCache.put(mediaId, bpm ?: NoBpm)
            return bpm
        }
        bpmCache.get(mediaId)?.let { return it.takeIf { value -> value > 0 } }
        val bpm = NativeAnalysisCacheCodec.readReliableBpm(cacheFile(mediaId))
        bpmCache.put(mediaId, bpm ?: NoBpm)
        return bpm
    }

    private fun reliableBpmOf(analysis: TrackAnalysis): Int? =
        analysis.takeIf { it.isBeatReliable }?.bpm?.roundToInt()

    fun lastFailure(mediaId: String): String? = failures.get(mediaId)
    internal fun optionalPrefetchAllowed(): Boolean = PlaybackWorkBudget.current(context).audioPrefetch

    private suspend fun decodeAndAnalyze(
        uri: Uri, key: String, wholeTrack: Boolean, progress: Progress,
        partial: MutableStateFlow<TrackAnalysis?>, demand: NativeAnalysisRequests.Demand,
    ): TrackAnalysis {
        val analyzer = StreamingTrackAnalyzer()
        val limitUs = (if (wholeTrack) NativeAnalysisPolicy.MaxTrackMs else NativeAnalysisPolicy.HeadMs) * 1_000L
        val resampler = MonoResampler()
        var lastPolicyCheck = -1000L
        var totalMs = 0L
        val owner = currentCoroutineContext()
        val outcome = StreamPcmDecoder.decode(
            dataSourceFactory(), uri, key, limitUs,
            onDuration = { durationUs -> totalMs = minOf(durationUs, limitUs) / 1_000L },
        ) { pcm, channels, sampleRate, presentationUs ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastPolicyCheck >= 1000L) {
                lastPolicyCheck = now
                owner.ensureActive()
                if (!PlaybackWorkBudget.nativeAnalysisAllowed(context, demand.forEditor)) throw BudgetStopped()
                priority(demand.forEditor)
            }
            resampler.push(pcm, channels, sampleRate, analyzer)
            progress.decodedUs = presentationUs
            if (partial.subscriptionCount.value > 0 && now - progress.lastPreviewAt >= PreviewEveryMs) {
                progress.lastPreviewAt = now
                analyzer.preview(totalMs)?.let { partial.value = it }
            }
        }
        owner.ensureActive()
        val complete = NativeAnalysisPolicy.wholeStream(outcome.reachedEnd, outcome.durationUs, outcome.lastPresentationUs)
        val analysis = analyzer.finish(complete, resampler.measuredPeakLevels())
            ?: error("insufficient audio for analysis")
        owner.ensureActive()
        // Do not mark the capped 15-minute head of a longer recording as the real tail.
        if (!NativeAnalysisPolicy.usable(analysis, wholeTrack)) error("audio ended before the requested coverage")
        return analysis
    }

    private fun write(id: Identity, analysis: TrackAnalysis) = runCatching {
        val target = cacheFile(id.mediaId)
        val temp = File.createTempFile("analysis-", ".tmp", cacheDir)
        try {
            NativeAnalysisCacheCodec.write(temp, id.source, analysis)
            if (temp.renameTo(target)) pruneDiskCache()
        } finally { temp.delete() }
    }

    private fun pruneDiskCache() {
        val files = cacheDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
        if (files.size <= 500) return
        files.sortBy { it.lastModified() }
        for (i in 0 until files.size - 450) files[i].delete()
    }

    private fun cacheFile(mediaId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(mediaId.toByteArray())
        val hex = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            hex[i * 2] = HexChars[b ushr 4]
            hex[i * 2 + 1] = HexChars[b and 0x0F]
        }
        return File(cacheDir, String(hex))
    }

    private companion object {
        const val NoBpm = -1
        val HexChars = "0123456789abcdef".toCharArray()
        const val EditorPriority = 4
        const val EditorTimeoutMs = 4 * 60_000L
        const val PreviewEveryMs = 700L
    }
}
