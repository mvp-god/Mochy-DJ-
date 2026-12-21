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

    fun load(independent: Boolean, retry: Boolean, restored: Boolean) {
        if (independent) this.independent.incrementAndGet() else synced.incrementAndGet()
        if (retry) retries.incrementAndGet()
        if (restored) restores.incrementAndGet()
    }

    fun audioSeek() { seeks.incrementAndGet() }
    fun playerError() { errors.incrementAndGet() }
    fun manualFailure() { manualFailures.incrementAndGet() }

    fun snapshot() = VisualPlaybackSnapshot(independent.get(), synced.get(), seeks.get(),
        retries.get(), restores.get(), errors.get(), manualFailures.get())
}
