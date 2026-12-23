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

    fun load(independent: Boolean, retry: Boolean, restored: Boolean) {
        if (independent) this.independent.incrementAndGet() else synced.incrementAndGet()
        if (retry) retries.incrementAndGet()
        if (restored) restores.incrementAndGet()
    }

    fun audioSeek() { seeks.incrementAndGet() }
    fun playerError() { errors.incrementAndGet() }
    fun manualFailure() { manualFailures.incrementAndGet() }

    fun canvasLoad() { canvasLoads.incrementAndGet() }
    fun canvasRetry() { canvasRetries.incrementAndGet() }
    fun canvasError() { canvasErrors.incrementAndGet() }
    fun canvasFallback() { canvasFallbacks.incrementAndGet() }
    fun canvasPolicySkip() { canvasPolicySkips.incrementAndGet() }

    fun snapshot() = VisualPlaybackSnapshot(independent.get(), synced.get(), seeks.get(),
        retries.get(), restores.get(), errors.get(), manualFailures.get(),
        canvasLoads.get(), canvasRetries.get(), canvasErrors.get(), canvasFallbacks.get(), canvasPolicySkips.get())
}
