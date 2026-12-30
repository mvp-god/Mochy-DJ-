package com.mochyy.mochymusic.ui.player.video

import java.util.concurrent.atomic.AtomicLong

internal data class VisualPlaybackSnapshot(
    val independentLoads: Long,
    val synchronizedLoads: Long,
    val audioSeeks: Long,
    val retries: Long,
    val restores: Long,
    val errors: Long,
    val manualFailures: Long,
    val canvasLoads: Long = 0L,
    val canvasRetries: Long = 0L,
    val canvasErrors: Long = 0L,
    val canvasFallbacks: Long = 0L,
    val canvasPolicySkips: Long = 0L,
    val decoderErrors: Long = 0L,
    val networkErrors: Long = 0L,
    val otherErrors: Long = 0L,
    val qualityReloads: Long = 0L,
    val watchdogRecoveries: Long = 0L,
    val activeVideoPlayers: Long = 0L,
    val droppedVideoFrames: Long = 0L,
    val effectiveVideoLines: Long = 0L,
    val expiredSources: Long = 0L,
    val refreshAttempts: Long = 0L,
    val refreshSuccesses: Long = 0L,
    val recoveryExhaustions: Long = 0L,
    val refreshQuartiles: List<Long> = listOf(0L, 0L, 0L, 0L),
    val terminalErrors: Long = 0L,
    val lateCallbacksDiscarded: Long = 0L,
    val verifiedRecoveries: Long = 0L,
    val smartCanvasLoads: Long = 0L,
    val smartCanvasCacheHits: Long = 0L,
    val smartCanvasFallbacks: Long = 0L,
    val sameSourceRetries: Long = 0L,
    val lastHttpStatus: Long = 0L,
    val smartCanvasFrames: Long = 0L,
    val smartCanvasRenderedLoops: Long = 0L,
)

/** Fixed counters only: no media IDs, origins, URLs or persistent telemetry. */
internal object VisualPlaybackDiagnostics {
    private val independent = AtomicLong()
    private val synced = AtomicLong()
    private val seeks = AtomicLong()
    private val retries = AtomicLong()
    private val restores = AtomicLong()
    private val errors = AtomicLong()
    private val manualFailures = AtomicLong()
    private val canvasLoads = AtomicLong()
    private val canvasRetries = AtomicLong()
    private val canvasErrors = AtomicLong()
    private val canvasFallbacks = AtomicLong()
    private val canvasPolicySkips = AtomicLong()
    private val decoderErrors = AtomicLong()
    private val networkErrors = AtomicLong()
    private val otherErrors = AtomicLong()
    private val qualityReloads = AtomicLong()
    private val watchdogRecoveries = AtomicLong()
    private val activeVideoPlayers = AtomicLong()
    private val droppedVideoFrames = AtomicLong()
    private val effectiveVideoLines = AtomicLong()
    private val expiredSources = AtomicLong()
    private val refreshAttempts = AtomicLong()
    private val refreshSuccesses = AtomicLong()
    private val recoveryExhaustions = AtomicLong()
    private val refreshQuartiles = Array(4) { AtomicLong() }
    private val terminalErrors = AtomicLong()
    private val lateCallbacksDiscarded = AtomicLong()
    private val verifiedRecoveries = AtomicLong()
    private val smartCanvasLoads = AtomicLong()
    private val smartCanvasCacheHits = AtomicLong()
    private val smartCanvasFallbacks = AtomicLong()
    private val sameSourceRetries = AtomicLong()
    private val lastHttpStatus = AtomicLong()
    private val smartCanvasFrames = AtomicLong()
    private val smartCanvasRenderedLoops = AtomicLong()
    fun smartCanvasFrame() { smartCanvasFrames.incrementAndGet() }
    fun smartCanvasRenderedLoop() { smartCanvasRenderedLoops.incrementAndGet() }
    fun sameSourceRetry() { sameSourceRetries.incrementAndGet() }
    fun errorStatus(status: Int?) { lastHttpStatus.set(status?.toLong() ?: 0L) }

    fun expiredSource() { expiredSources.incrementAndGet() }
    fun recoveryExhausted() { recoveryExhaustions.incrementAndGet() }
    fun refreshSuccess() { refreshSuccesses.incrementAndGet() }
    fun refreshAttempt(songPositionMs: Long, songDurationMs: Long) {
        refreshAttempts.incrementAndGet()
        if (songDurationMs > 0 && songPositionMs >= 0) {
            val quarter = (songPositionMs.toDouble() / songDurationMs * 4).toInt().coerceIn(0, 3)
            refreshQuartiles[quarter].incrementAndGet()
        }
    }

    fun load(independent: Boolean, retry: Boolean, restored: Boolean) {
        if (independent) this.independent.incrementAndGet() else synced.incrementAndGet()
        if (retry) retries.incrementAndGet()
        if (restored) restores.incrementAndGet()
    }

    fun audioSeek() { seeks.incrementAndGet() }
    fun playerError(decoder: Boolean = false, network: Boolean = false) {
        errors.incrementAndGet()
        when {
            decoder -> decoderErrors.incrementAndGet()
            network -> networkErrors.incrementAndGet()
            else -> otherErrors.incrementAndGet()
        }
    }
    fun qualityReload() { qualityReloads.incrementAndGet() }
    fun watchdogRecovery() { watchdogRecoveries.incrementAndGet() }
    fun playerStarted() { activeVideoPlayers.incrementAndGet() }
    fun playerStopped() {
        if (activeVideoPlayers.updateAndGet { (it - 1L).coerceAtLeast(0L) } == 0L) {
            effectiveVideoLines.set(0L)
        }
    }
    fun droppedFrames(count: Int) { droppedVideoFrames.addAndGet(count.coerceAtLeast(0).toLong()) }
    fun resolution(lines: Int) { effectiveVideoLines.set(lines.coerceAtLeast(0).toLong()) }
    fun manualFailure() { manualFailures.incrementAndGet() }

    fun canvasLoad() { canvasLoads.incrementAndGet() }
    fun canvasRetry() { canvasRetries.incrementAndGet() }
    fun canvasError() { canvasErrors.incrementAndGet() }
    fun canvasFallback() { canvasFallbacks.incrementAndGet() }
    fun canvasPolicySkip() { canvasPolicySkips.incrementAndGet() }
    fun terminalError() { terminalErrors.incrementAndGet() }
    fun lateCallbackDiscarded() { lateCallbacksDiscarded.incrementAndGet() }
    fun verifiedRecovery() { verifiedRecoveries.incrementAndGet() }
    fun smartCanvasLoad(cacheHit: Boolean = false) {
        smartCanvasLoads.incrementAndGet()
        if (cacheHit) smartCanvasCacheHits.incrementAndGet()
    }
    fun smartCanvasFallback() { smartCanvasFallbacks.incrementAndGet() }

    fun snapshot() = VisualPlaybackSnapshot(independent.get(), synced.get(), seeks.get(),
        retries.get(), restores.get(), errors.get(), manualFailures.get(),
        canvasLoads.get(), canvasRetries.get(), canvasErrors.get(), canvasFallbacks.get(), canvasPolicySkips.get(),
        decoderErrors.get(), networkErrors.get(), otherErrors.get(), qualityReloads.get(), watchdogRecoveries.get(),
        activeVideoPlayers.get(), droppedVideoFrames.get(), effectiveVideoLines.get(),
        expiredSources.get(), refreshAttempts.get(), refreshSuccesses.get(), recoveryExhaustions.get(),
        refreshQuartiles.map { it.get() },
        terminalErrors.get(), lateCallbacksDiscarded.get(), verifiedRecoveries.get(),
        smartCanvasLoads.get(), smartCanvasCacheHits.get(), smartCanvasFallbacks.get(), sameSourceRetries.get(), lastHttpStatus.get(), smartCanvasFrames.get(), smartCanvasRenderedLoops.get())
}

