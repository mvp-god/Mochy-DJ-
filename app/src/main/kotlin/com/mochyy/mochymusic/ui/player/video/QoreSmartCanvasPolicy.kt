package com.mochyy.mochymusic.ui.player.video

import androidx.compose.runtime.Immutable

enum class QoreSmartCanvasDurationMode(val storedValue: String, val targetDurationMs: Long?) {
    AUTO("AUTO", 30_000L),
    LOOP_10("LOOP_10", 10_000L),
    LOOP_15("LOOP_15", 15_000L),
    LOOP_30("LOOP_30", 30_000L),
    LOOP_60("LOOP_60", 60_000L),
    FULL("FULL", null);

    companion object {
        fun fromStored(raw: String?): QoreSmartCanvasDurationMode =
            entries.firstOrNull { it.storedValue.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class QoreSmartCanvasQualityMode(val storedValue: String, val maxShortSide: Int?) {
    AUTO("AUTO", null),
    P360("360p", 360),
    P480("480p", 480),
    P720("720p", 720);

    companion object {
        fun fromStored(raw: String?): QoreSmartCanvasQualityMode =
            entries.firstOrNull { it.storedValue.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

@Immutable
data class QoreSmartCanvasConfig(
    val enabled: Boolean = QoreSmartCanvasPreferences.DefaultEnabled,
    val durationMode: QoreSmartCanvasDurationMode = QoreSmartCanvasDurationMode.AUTO,
    val qualityMode: QoreSmartCanvasQualityMode = QoreSmartCanvasQualityMode.AUTO,
    val syncWithTrack: Boolean = QoreSmartCanvasPreferences.DefaultSyncWithTrack,
    val autoOptimize: Boolean = QoreSmartCanvasPreferences.DefaultAutoOptimize,
    val cacheLimitMiB: Int = QoreSmartCanvasPreferences.DefaultCacheLimitMiB,
)

@Immutable
data class QoreSmartCanvasClipPlan(
    val requestedDurationMs: Long?,
    val effectiveDurationMs: Long?,
    val startPositionUs: Long,
    val endPositionUs: Long?,
    val usesClipping: Boolean,
    val adaptedToShortSource: Boolean,
)

@Immutable
data class QoreVisualSourceAuthorization(
    val canCacheToDisk: Boolean,
    val canClipLoop: Boolean,
    val reason: String,
)

/**
 * Política pura de Smart Canvas: duración/recorte, calidad térmica, sincronización y autorización de caché.
 * No promete reducción de FPS del decodificador donde Media3/MediaCodec no garantiza control estable.
 */
object QoreSmartCanvasPolicy {
    private const val AutoThermalLoopMs = 15_000L
    private const val UsPerMs = 1_000L

    private val NonCacheableHostFragments = listOf(
        "youtube.com",
        "youtu.be",
        "googlevideo.com",
        "ytimg.com",
    )

    fun sanitizeCacheLimitMiB(limitMiB: Int): Int =
        if (limitMiB in QoreSmartCanvasPreferences.AllowedCacheLimitsMiB) {
            limitMiB
        } else {
            QoreSmartCanvasPreferences.DefaultCacheLimitMiB
        }

    /**
     * Calcula el plan de recorte real para Media3 ClippingMediaSource + REPEAT_MODE_ONE.
     * Si el video origen es más corto que el bucle solicitado, se reproduce completo sin recorte fuera de rango.
     */
    fun planClip(
        config: QoreSmartCanvasConfig,
        sourceDurationMs: Long,
        powerSaver: Boolean = false,
        thermalStatus: Int = 0,
    ): QoreSmartCanvasClipPlan {
        if (!config.enabled || config.durationMode == QoreSmartCanvasDurationMode.FULL) {
            return QoreSmartCanvasClipPlan(
                requestedDurationMs = null,
                effectiveDurationMs = sourceDurationMs.takeIf { it > 0L },
                startPositionUs = 0L,
                endPositionUs = null,
                usesClipping = false,
                adaptedToShortSource = false,
            )
        }

        val requestedMs = when {
            config.durationMode == QoreSmartCanvasDurationMode.AUTO &&
                config.autoOptimize && (powerSaver || thermalStatus >= 2) -> AutoThermalLoopMs
            else -> config.durationMode.targetDurationMs
        } ?: return QoreSmartCanvasClipPlan(
            requestedDurationMs = null,
            effectiveDurationMs = sourceDurationMs.takeIf { it > 0L },
            startPositionUs = 0L,
            endPositionUs = null,
            usesClipping = false,
            adaptedToShortSource = false,
        )

        if (sourceDurationMs > 0L && sourceDurationMs <= requestedMs) {
            return QoreSmartCanvasClipPlan(
                requestedDurationMs = requestedMs,
                effectiveDurationMs = sourceDurationMs,
                startPositionUs = 0L,
                endPositionUs = null,
                usesClipping = false,
                adaptedToShortSource = true,
            )
        }

        return QoreSmartCanvasClipPlan(
            requestedDurationMs = requestedMs,
            effectiveDurationMs = requestedMs,
            startPositionUs = 0L,
            endPositionUs = requestedMs * UsPerMs,
            usesClipping = true,
            adaptedToShortSource = false,
        )
    }

    /**
     * Resuelve el límite efectivo de líneas verticales (360p/480p/720p) combinando preferencia,
     * capacidad del dispositivo y estado térmico real.
     */
    fun resolveMaxVideoLines(
        config: QoreSmartCanvasConfig,
        powerSaver: Boolean,
        thermalStatus: Int,
        highVisualCapability: Boolean,
        baseAutoCapLines: Int = 720,
    ): Int {
        val preferred = config.qualityMode.maxShortSide ?: baseAutoCapLines.coerceAtMost(720)
        if (!config.autoOptimize) return preferred

        val thermalCap = when {
            powerSaver || thermalStatus >= 3 -> 360
            thermalStatus >= 2 || !highVisualCapability -> 480
            else -> 720
        }
        return minOf(preferred, thermalCap)
    }

    /**
     * Comportamiento explícito de sincronización:
     * En modo independiente (syncWithTrack = false), un seek del audio NUNCA mueve el video.
     */
    fun shouldAudioSeekMoveVisual(config: QoreSmartCanvasConfig): Boolean =
        config.enabled && config.syncWithTrack

    /**
     * Evalúa si una fuente visual puede escribirse en QoreSmartCanvasCache.
     * Nunca se eluden controles de acceso, DRM ni términos de YouTube.
     */
    fun evaluateSourceAuthorization(
        uriString: String?,
        sourceAuthorizesCaching: Boolean,
        isDrmProtected: Boolean = false,
    ): QoreVisualSourceAuthorization {
        if (isDrmProtected) {
            return QoreVisualSourceAuthorization(
                canCacheToDisk = false,
                canClipLoop = false,
                reason = "DRM_PROTECTED_NO_CACHE",
            )
        }
        val normalized = uriString?.lowercase().orEmpty()
        val isRestrictedOrigin = NonCacheableHostFragments.any { normalized.contains(it) }
        if (isRestrictedOrigin) {
            return QoreVisualSourceAuthorization(
                canCacheToDisk = false,
                canClipLoop = true,
                reason = "ORIGIN_DISALLOWS_DISK_CACHE",
            )
        }
        if (!sourceAuthorizesCaching) {
            return QoreVisualSourceAuthorization(
                canCacheToDisk = false,
                canClipLoop = true,
                reason = "SOURCE_NOT_AUTHORIZED_FOR_CACHE",
            )
        }
        return QoreVisualSourceAuthorization(
            canCacheToDisk = true,
            canClipLoop = true,
            reason = "AUTHORIZED_CACHEABLE_SOURCE",
        )
    }
}
