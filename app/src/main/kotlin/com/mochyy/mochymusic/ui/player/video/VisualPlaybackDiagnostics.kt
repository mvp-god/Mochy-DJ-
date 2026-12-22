package com.mochyy.mochymusic.ui.player.video

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class VisualPlaybackSnapshot(
    val independentLoads: Long,
    val synchronizedLoads: Long,
    val audioSeeks: Long,
    val retries: Long,
    val restores: Long,
    val errors: Long,
    val manualFailures: Long,
    val smartCanvasMode: String = "AUTO",
    val requestedDurationMs: Long = 0L,
    val effectiveDurationMs: Long = 0L,
    val effectiveQualityLines: Int = 0,
    val activeVisualSessions: Int = 0,
    val surfaceAttached: Boolean = false,
    val visualCacheBytes: Long = 0L,
    val cacheHits: Long = 0L,
    val cacheMisses: Long = 0L,
    val lastErrorCode: Int = 0,
    val fallbackReason: String = "NONE",
    val animationTier: String = "FULL",
    val thermalStatus: Int = 0,
    val powerSaver: Boolean = false,
)

/** Fixed counters & sanitized state only: no media IDs, origins, URLs, tokens or persistent telemetry. */
internal object VisualPlaybackDiagnostics {
    private val independent = AtomicLong()
    private val synced = AtomicLong()
    private val seeks = AtomicLong()
    private val retries = AtomicLong()
    private val restores = AtomicLong()
    private val errors = AtomicLong()
    private val manualFailures = AtomicLong()

    private val smartCanvasMode = AtomicReference("AUTO")
    private val requestedDurationMs = AtomicLong()
    private val effectiveDurationMs = AtomicLong()
    private val effectiveQualityLines = AtomicInteger()
    private val activeVisualSessions = AtomicInteger()
    private val surfaceAttached = AtomicReference(false)
    private val visualCacheBytes = AtomicLong()
    private val cacheHits = AtomicLong()
    private val cacheMisses = AtomicLong()
    private val lastErrorCode = AtomicInteger()
    private val fallbackReason = AtomicReference("NONE")
    private val animationTier = AtomicReference("FULL")
    private val thermalStatus = AtomicInteger()
    private val powerSaver = AtomicReference(false)

    fun load(independent: Boolean, retry: Boolean, restored: Boolean) {
        if (independent) this.independent.incrementAndGet() else synced.incrementAndGet()
        if (retry) retries.incrementAndGet()
        if (restored) restores.incrementAndGet()
    }

    fun audioSeek() { seeks.incrementAndGet() }
    fun playerError() { errors.incrementAndGet() }
    fun manualFailure() { manualFailures.incrementAndGet() }
    fun cacheHit() { cacheHits.incrementAndGet() }
    fun cacheMiss() { cacheMisses.incrementAndGet() }
    fun updateCacheBytes(bytes: Long) { visualCacheBytes.set(bytes.coerceAtLeast(0L)) }

    fun updateSmartCanvasState(mode: String, requestedDurationMs: Long, effectiveDurationMs: Long) {
        smartCanvasMode.set(mode)
        this.requestedDurationMs.set(requestedDurationMs.coerceAtLeast(0L))
        this.effectiveDurationMs.set(effectiveDurationMs.coerceAtLeast(0L))
    }

    fun updateQualityAndRuntime(
        effectiveQualityLines: Int,
        activeVisualSessions: Int,
        surfaceAttached: Boolean,
        animationTier: String = this.animationTier.get(),
        thermalStatus: Int = this.thermalStatus.get(),
        powerSaver: Boolean = this.powerSaver.get(),
    ) {
        this.effectiveQualityLines.set(effectiveQualityLines.coerceAtLeast(0))
        this.activeVisualSessions.set(activeVisualSessions.coerceAtLeast(0))
        this.surfaceAttached.set(surfaceAttached)
        this.animationTier.set(animationTier)
        this.thermalStatus.set(thermalStatus.coerceAtLeast(0))
        this.powerSaver.set(powerSaver)
    }

    fun recordVisualError(errorCode: Int, fallbackReason: String?) {
        errors.incrementAndGet()
        lastErrorCode.set(errorCode)
        if (!fallbackReason.isNullOrBlank()) {
            this.fallbackReason.set(fallbackReason)
        }
    }

    fun snapshot() = VisualPlaybackSnapshot(
        independentLoads = independent.get(),
        synchronizedLoads = synced.get(),
        audioSeeks = seeks.get(),
        retries = retries.get(),
        restores = restores.get(),
        errors = errors.get(),
        manualFailures = manualFailures.get(),
        smartCanvasMode = smartCanvasMode.get(),
        requestedDurationMs = requestedDurationMs.get(),
        effectiveDurationMs = effectiveDurationMs.get(),
        effectiveQualityLines = effectiveQualityLines.get(),
        activeVisualSessions = activeVisualSessions.get(),
        surfaceAttached = surfaceAttached.get(),
        visualCacheBytes = visualCacheBytes.get(),
        cacheHits = cacheHits.get(),
        cacheMisses = cacheMisses.get(),
        lastErrorCode = lastErrorCode.get(),
        fallbackReason = fallbackReason.get(),
        animationTier = animationTier.get(),
        thermalStatus = thermalStatus.get(),
        powerSaver = powerSaver.get(),
    )
}
