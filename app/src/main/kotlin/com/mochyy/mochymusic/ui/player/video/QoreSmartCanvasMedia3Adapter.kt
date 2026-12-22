package com.mochyy.mochymusic.ui.player.video

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource

/**
 * Adaptador Media3 para Qore Smart Canvas sobre la sesión existente [YouTubeVideoSession].
 *
 * - No crea ningún segundo ExoPlayer.
 * - Aplica [ClippingMediaSource] únicamente cuando el modo Smart Canvas acota la duración
 *   por debajo de la duración real del origen (REPEAT_MODE_ONE ya activo en YouTubeVideoSession).
 * - Solo envuelve [CacheDataSource.Factory] cuando [QoreSmartCanvasPolicy.evaluateSourceAuthorization]
 *   confirma que el origen autoriza caché en disco (nunca para YouTube ni contenido DRM).
 */
@UnstableApi
object QoreSmartCanvasMedia3Adapter {

    fun wrapDataSourceIfAuthorized(
        context: Context,
        upstreamFactory: DataSource.Factory,
        uriString: String?,
        config: QoreSmartCanvasConfig,
        sourceAuthorizesCaching: Boolean,
        isDrmProtected: Boolean = false,
    ): DataSource.Factory {
        val auth = QoreSmartCanvasPolicy.evaluateSourceAuthorization(
            uriString = uriString,
            sourceAuthorizesCaching = sourceAuthorizesCaching,
            isDrmProtected = isDrmProtected,
        )
        if (!config.enabled || !auth.canCacheToDisk) {
            return upstreamFactory
        }
        val cache = QoreSmartCanvasCache.acquire(context, config.cacheLimitMiB)
        VisualPlaybackDiagnostics.updateCacheBytes(QoreSmartCanvasCache.currentBytes(context))
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setEventListener(
                object : CacheDataSource.EventListener {
                    override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                        if (cachedBytesRead > 0L) QoreSmartCanvasCache.recordHit()
                    }

                    override fun onCacheIgnored(reason: Int) {
                        QoreSmartCanvasCache.recordMiss()
                    }
                },
            )
    }

    fun applySmartCanvasClipping(
        source: MediaSource,
        sourceDurationMs: Long,
        config: QoreSmartCanvasConfig,
        powerSaver: Boolean = false,
        thermalStatus: Int = 0,
    ): MediaSource {
        val plan = QoreSmartCanvasPolicy.planClip(
            config = config,
            sourceDurationMs = sourceDurationMs,
            powerSaver = powerSaver,
            thermalStatus = thermalStatus,
        )
        VisualPlaybackDiagnostics.updateSmartCanvasState(
            mode = if (config.enabled) config.durationMode.storedValue else "OFF",
            requestedDurationMs = plan.requestedDurationMs ?: 0L,
            effectiveDurationMs = plan.effectiveDurationMs ?: 0L,
        )
        val endUs = plan.endPositionUs ?: return source
        if (!plan.usesClipping) return source
        return ClippingMediaSource(source, plan.startPositionUs, endUs)
    }
}
