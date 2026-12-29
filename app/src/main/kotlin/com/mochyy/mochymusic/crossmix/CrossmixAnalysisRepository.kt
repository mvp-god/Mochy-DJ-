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
    private val rhythmRetryGate = NativeRhythmRetryGate()
    private val cacheDir = File(context.cacheDir, "crossmix-analysis-v2").also { it.mkdirs() }
    /** Emits mediaId whenever a track gains or improves a reliable beat grid. */
    val rhythmUpdates = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 16)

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

    internal fun rhythmSourceKey(item: MediaItem): String? =
        identity(item)?.let { "${it.mediaId}|${it.source}" }

    /** Remaining retry cooldown (ms) without opening a slot or mutating counters. */
    internal fun remainingCooldownMs(item: MediaItem, forEditor: Boolean = false): Long {
        val id = identity(item) ?: return 0L
        return retryGate.remainingCooldownMs("${id.mediaId}|${id.source}", android.os.SystemClock.elapsedRealtime(), forEditor)
    }

    /** True when confirmed rhythm work can start right now without hitting cooldown or budget block. */
    internal fun canStartRhythmNow(item: MediaItem): Boolean {
        if (com.mochyy.mochymusic.module.ExperimentalAudioSources.isMediaId(item.mediaId)) return false
        val id = identity(item) ?: return false
        val key = "${id.mediaId}|${id.source}"
        if (requests.isActive(key)) return true
        val now = android.os.SystemClock.elapsedRealtime()
        return retryGate.remainingCooldownMs(key, now, false) == 0L &&
            PlaybackWorkBudget.nativeAnalysisAllowed(context, false, priority = true)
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

    /** Structured diagnostic reason for a track's current rhythm grid state (no I/O or decode). */
    fun diagnoseRhythm(item: MediaItem): String {
        val experimental = com.mochyy.mochymusic.module.ExperimentalAudioSources.isMediaId(item.mediaId)
        val id = identity(item)
        val analysis = cached(item)
        val failure = lastFailure(id?.mediaId ?: item.mediaId)
        val queued = id != null && requests.isActive("${id.mediaId}|${id.source}")
        return NativeAnalysisPolicy.diagnoseDeckRhythm(analysis, failure, experimental, queued)
    }

    suspend fun analyze(item: MediaItem, wholeTrack: Boolean, forEditor: Boolean = false,
                        rhythmRequired: Boolean = false,
                        earlyReturnOnReliableHead: Boolean = false,
                        onPartial: ((TrackAnalysis) -> Unit)? = null): TrackAnalysis? {
        // Experimental catalog streams are direct playback only: no secondary analysis fetch.
        if (com.mochyy.mochymusic.module.ExperimentalAudioSources.isMediaId(item.mediaId)) {
            // Direct-only sources may expose already observed playback PCM, never a new fetch.
            return cached(item)?.also { onPartial?.invoke(it) }
        }
        val id = identity(item) ?: run {
            if (item.mediaId.isNotBlank()) failures.put(item.mediaId, "source_unavailable: missing local config")
            return null
        }
        val requestKey = "${id.mediaId}|${id.source}"
        val earlyHead = earlyReturnOnReliableHead && !wholeTrack && rhythmRequired
        // A whole request can join an already running head without opening another decoder.
        // If it arrived after that job started and still needs more coverage, permit one sequential promotion.
        repeat(2) {
            cached(item)?.takeIf {
                (earlyHead && NativeAnalysisPolicy.rhythmHeadReady(it)) ||
                    (NativeAnalysisPolicy.rhythmUsable(it, wholeTrack, rhythmRequired) && (!rhythmRequired || it.queenMaryReviewed))
            }?.let {
                QoreNativeAnalysisDiagnostics.cacheHit(false); return it
            }
            if (!forEditor && !requests.isActive(requestKey) &&
                retryGate.remainingCooldownMs(requestKey, android.os.SystemClock.elapsedRealtime(), false) > 0L
            ) {
                failures.put(id.mediaId, "retry_cooldown")
                return cached(item)
            }
            val lease = requests.acquire(requestKey, wholeTrack, forEditor, rhythmRequired) { demand ->
                val partial = MutableStateFlow<TrackAnalysis?>(null)
                if (rhythmRequired) traceRhythm(id, "queued", wholeTrack)
                val job = scope.async(start = CoroutineStart.LAZY) {
                    try {
                        // Includes time spent waiting for a currently open manual audio report or another song.
                        withTimeoutOrNull(if (demand.forEditor) EditorTimeoutMs else 60_000L) {
                            useAnalysisSlot {
                                val whole = demand.wholeTrack
                                val editor = demand.forEditor
                                val rhythm = demand.rhythmRequired
                                demand.executedRhythm = rhythm
                                demand.executedWhole = whole
                                demand.executedEditor = editor
                                val cached = getDiskOrMemory(id)
                                if ((!whole && rhythm && NativeAnalysisPolicy.rhythmHeadReady(cached)) ||
                                    (NativeAnalysisPolicy.rhythmUsable(cached, whole, rhythm) && (!rhythm || cached?.queenMaryReviewed == true))) {
                                    failures.remove(id.mediaId)
                                    return@useAnalysisSlot cached
                                }
                                val recovering = rhythm && cached != null && (!cached.isBeatReliable || !cached.queenMaryReviewed)
                                val clock = android.os.SystemClock.elapsedRealtime()
                                if (recovering && !rhythmRetryGate.allows(requestKey, clock)) {
                                    failures.put(id.mediaId, "rhythm recovery bounded: low confidence")
                                    return@useAnalysisSlot cached
                                }
                                // A reliable-head request necessarily requires rhythm; consult the shared demand, not the first caller.
                                val priorityWork = rhythm
                                if (!PlaybackWorkBudget.nativeAnalysisAllowed(context, editor, priority = priorityWork)) {
                                    QoreNativeAnalysisDiagnostics.policySkip()
                                    failures.put(id.mediaId, "budget_paused")
                                    return@useAnalysisSlot null
                                }
                                // Cache and manual editor requests bypass a brief cooldown.
                                // Repeated planning after a cancellation cannot immediately reopen
                                // the same native source and spend that CPU/network work again.
                                if (!retryGate.allows(requestKey, android.os.SystemClock.elapsedRealtime(), editor)) {
                                    QoreNativeAnalysisDiagnostics.retrySkip()
                                    failures.put(id.mediaId, "retry_cooldown")
                                    return@useAnalysisSlot null
                                }
                                if (recovering) rhythmRetryGate.begin(requestKey, clock)
                                val progress = Progress()
                                val timeout = when { editor -> EditorTimeoutMs; whole -> 60_000L; else -> 40_000L }
                                val result = withTimeoutOrNull(timeout) {
                                    val started = android.os.SystemClock.elapsedRealtime()
                                    QoreNativeAnalysisDiagnostics.begin()
                                    var success = false
                                    try {
                                        priority(editor)
                                        if (rhythm) traceRhythm(id, "started", whole)
                                        decodeAndAnalyze(id, whole, progress, partial, demand)
                                            .also { success = true }
                                    } finally {
                                        priority(false)
                                        val ended = android.os.SystemClock.elapsedRealtime()
                                        if (success) retryGate.completed(requestKey)
                                        else retryGate.interrupted(requestKey, ended)
                                        QoreNativeAnalysisDiagnostics.end(ended - started, success)
                                        if (rhythm && !success) traceRhythm(id, "interrupted after ${progress.decodedUs / 1000L}ms", whole)
                                    }
                                }
                                if (result != null) {
                                    currentCoroutineContext().ensureActive()
                                    if (result.isBeatReliable && (!rhythm || result.queenMaryReviewed)) {
                                        rhythmRetryGate.recovered(requestKey)
                                        failures.remove(id.mediaId)
                                    } else if (rhythm) {
                                        if (!recovering) rhythmRetryGate.begin(requestKey, clock)
                                        failures.put(id.mediaId, "rhythm not reliable in observed audio")
                                    } else failures.remove(id.mediaId)
                                    keep(id, result)
                                    if (rhythm) traceRhythm(
                                        id,
                                        "${if (NativeAnalysisPolicy.rhythmHeadReady(result)) "ready" else "no_grid"} ${result.analyzedMs}ms eos=${result.complete}",
                                        whole,
                                    )
                                } else failures.put(id.mediaId, "analysis timeout after ${timeout / 1_000L}s")
                                result
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: BudgetStopped) {
                        QoreNativeAnalysisDiagnostics.policySkip()
                        failures.put(id.mediaId, "budget_paused")
                        null
                    } catch (error: Exception) {
                        failures.put(id.mediaId, "analysis failed: ${error.javaClass.simpleName}")
                        null
                    } finally {
                        requests.finished(requestKey, demand)
                    }
                }
                Pending(job, partial)
            } ?: run {
                QoreNativeAnalysisDiagnostics.queueDrop()
                failures.put(id.mediaId, "queue_full")
                return null
            }
            if (lease.joined) QoreNativeAnalysisDiagnostics.joined()
            val result = try {
                // Caller deadline includes time queued on the single executor, before the job starts.
                withTimeoutOrNull(if (forEditor) EditorTimeoutMs else 60_000L) {
                    lease.work.job.start()
                    if (earlyHead) {
                        val early = CompletableDeferred<TrackAnalysis?>()
                        coroutineScope {
                            val watch = launch {
                                lease.work.partial.collect { part ->
                                    if (part != null) {
                                        onPartial?.invoke(part)
                                        if (NativeAnalysisPolicy.rhythmHeadReady(part)) early.complete(part)
                                    }
                                }
                            }
                            val full = launch { early.complete(lease.work.job.await()) }
                            try { early.await() } finally {
                                watch.cancel()
                                full.cancel()
                            }
                        }
                    } else if (onPartial == null) lease.work.job.await()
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
            if ((earlyHead && NativeAnalysisPolicy.rhythmHeadReady(result)) ||
                NativeAnalysisPolicy.rhythmUsable(result, wholeTrack, rhythmRequired)) return cached(item) ?: result
            val promotion = (wholeTrack && lease.demand.executedWhole == false) ||
                (forEditor && lease.demand.executedEditor == false) ||
                (rhythmRequired && lease.demand.executedRhythm == false)
            if (!promotion) return cached(item) ?: result
        }
        return null
    }

    /** PCM copied from the actual playback route. Only a continuous origin-zero head is accepted;
     * never opens a source or promotes incomplete mono evidence to full-track silence evidence. */
    suspend fun ingestPlaybackWindow(item: MediaItem, mono: FloatArray, sampleRate: Int, startMs: Long): TrackAnalysis? {
        val id = identity(item) ?: return null
        if (!NativeAnalysisPolicy.playbackWindowValid(mono.size, sampleRate, startMs)) return null
        return withContext(dispatcher) {
            useAnalysisSlot {
                val existing = getDiskOrMemory(id)
                if (existing?.isBeatReliable == true && existing.queenMaryReviewed && existing.beatsMs.last() >= 14_000L) return@useAnalysisSlot existing
                if (!PlaybackWorkBudget.nativeAnalysisAllowed(context, false, priority = true)) return@useAnalysisSlot null
                val analyzer = StreamingTrackAnalyzer(queenMary = true)
                val targetRate = StreamingTrackAnalyzer.SampleRate
                val outputCount = (mono.size.toLong() * targetRate / sampleRate).toInt()
                val buffer = FloatArray(8192)
                var offset = 0
                while (offset < outputCount) {
                    currentCoroutineContext().ensureActive()
                    if (!PlaybackWorkBudget.nativeAnalysisAllowed(context, false, priority = true)) return@useAnalysisSlot null
                    val count = minOf(buffer.size, outputCount - offset)
                    for (i in 0 until count) {
                        val position = (offset + i) * sampleRate.toDouble() / targetRate
                        val index = position.toInt().coerceAtMost(mono.lastIndex)
                        val fraction = (position - index).toFloat()
                        val a = mono[index]
                        val b = mono[minOf(index + 1, mono.lastIndex)]
                        if (!a.isFinite() || !b.isFinite()) return@useAnalysisSlot null
                        buffer[i] = (a + (b - a) * fraction).coerceIn(-1f, 1f)
                    }
                    analyzer.feed(buffer, count)
                    offset += count
                }
                val evidence = analyzer.finish(false, FloatArray(0)) ?: return@useAnalysisSlot null
                currentCoroutineContext().ensureActive()
                keep(id, evidence)
                cached(item) ?: evidence
            }
        }
    }

    private fun priority(editor: Boolean) {
        runCatching { android.os.Process.setThreadPriority(if (editor) EditorPriority else android.os.Process.THREAD_PRIORITY_BACKGROUND) }
    }

    /** The explicit audio analysis sheet may offer full results of the same source. */
    fun keep(item: MediaItem, analysis: TrackAnalysis) {
        identity(item)?.let { keep(it, analysis.copy(peakRms = FloatArray(0))) }
    }

    @Synchronized private fun keep(id: Identity, analysis: TrackAnalysis) {
        val current = memory.get(id.mediaId)?.takeIf { it.source == id.source }?.analysis
            ?: NativeAnalysisCacheCodec.read(cacheFile(id.mediaId), id.source)?.analysis
        val merged = NativeAnalysisPolicy.mergeEvidence(current, analysis)
        if (merged === current) return
        memory.put(id.mediaId, NativeAnalysisCacheCodec.Stored(id.source, merged))
        bpmCache.put(id.mediaId, reliableBpmOf(merged) ?: NoBpm)
        write(id, merged)
        if (merged.isBeatReliable && (current == null || !current.isBeatReliable || merged.beatsMs.size > current.beatsMs.size)) {
            rhythmUpdates.tryEmit(id.mediaId)
        }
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

    private fun traceRhythm(id: Identity, stage: String, whole: Boolean) {
        android.util.Log.d("Crossmix", "rhythm ${if (whole) "whole" else "head"} ${id.source.take(12)}: $stage")
    }

    private suspend fun decodeAndAnalyze(
        id: Identity, wholeTrack: Boolean, progress: Progress,
        partial: MutableStateFlow<TrackAnalysis?>, demand: NativeAnalysisRequests.Demand,
    ): TrackAnalysis {
        val rhythm = demand.rhythmRequired
        val boundedHead = rhythm && !wholeTrack
        val analyzer = StreamingTrackAnalyzer(queenMary = rhythm)
        val limitUs = when {
            wholeTrack -> NativeAnalysisPolicy.MaxTrackMs
            boundedHead -> NativeAnalysisPolicy.MaxRhythmHeadMs
            else -> NativeAnalysisPolicy.HeadMs
        } * 1_000L
        val resampler = MonoResampler()
        var lastPolicyCheck = -1000L
        var totalMs = 0L
        var rhythmWindowDone = false
        var rhythmPreview: TrackAnalysis? = null
        val owner = currentCoroutineContext()
        val outcome = StreamPcmDecoder.decode(
            dataSourceFactory(), id.uri, id.cacheKey, limitUs,
            onDuration = { durationUs -> totalMs = minOf(durationUs, limitUs) / 1_000L },
            stopAfterPcm = { boundedHead && NativeAnalysisPolicy.rhythmHeadReady(rhythmPreview) },
        ) { pcm, channels, sampleRate, presentationUs ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastPolicyCheck >= 1000L) {
                lastPolicyCheck = now
                owner.ensureActive()
                if (!PlaybackWorkBudget.nativeAnalysisAllowed(
                        context,
                        demand.forEditor,
                        priority = demand.rhythmRequired,
                    )
                ) throw BudgetStopped()
                if (demand.rhythmRequired && PlaybackWorkBudget.isPriorityVoiceAudible()) delay(150L)
                priority(demand.forEditor)
            }
            resampler.push(pcm, channels, sampleRate, analyzer)
            progress.decodedUs = presentationUs
            if (rhythm && !rhythmWindowDone && analyzer.analyzedMs >= NativeAnalysisPolicy.EarlyRhythmHeadMs) {
                rhythmWindowDone = true
                rhythmPreview = analyzer.finish(false, resampler.measuredPeakLevels())
                rhythmPreview?.takeIf { !boundedHead && NativeAnalysisPolicy.rhythmHeadReady(it) }?.let {
                    keep(id, it)
                    partial.value = it
                    traceRhythm(id, "head_ready ${it.analyzedMs}ms", wholeTrack)
                }
            }
            if (!demand.rhythmRequired && partial.subscriptionCount.value > 0 && now - progress.lastPreviewAt >= PreviewEveryMs) {
                progress.lastPreviewAt = now
                analyzer.preview(totalMs)?.let { partial.value = it }
            }
        }
        owner.ensureActive()
        if (boundedHead && NativeAnalysisPolicy.rhythmHeadReady(rhythmPreview)) return checkNotNull(rhythmPreview)
        val complete = NativeAnalysisPolicy.wholeStream(outcome.reachedEnd, outcome.durationUs, outcome.lastPresentationUs)
        val analysis = analyzer.finish(complete, resampler.measuredPeakLevels())
            ?: error("insufficient audio for analysis")
        owner.ensureActive()
        // Do not mark the capped 15-minute head of a longer recording as the real tail.
        if (!boundedHead && !NativeAnalysisPolicy.usable(analysis, wholeTrack)) error("audio ended before the requested coverage")
        return NativeAnalysisPolicy.mergeEvidence(rhythmPreview, analysis)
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
