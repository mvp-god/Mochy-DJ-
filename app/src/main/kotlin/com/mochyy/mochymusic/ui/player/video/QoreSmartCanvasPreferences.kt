package com.mochyy.mochymusic.ui.player.video

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get

/**
 * Claves DataStore para Qore Smart Canvas 3.4.4.
 * Conserva intactas las claves heredadas de video/canvas y añade únicamente las nuevas preferencias.
 */
object QoreSmartCanvasPreferences {
    val EnabledKey = booleanPreferencesKey("qore_smart_canvas_enabled")
    val DurationModeKey = stringPreferencesKey("qore_smart_canvas_duration_mode")
    val QualityModeKey = stringPreferencesKey("qore_smart_canvas_quality_mode")
    val SyncWithTrackKey = booleanPreferencesKey("qore_smart_canvas_sync_with_track")
    val AutoOptimizeKey = booleanPreferencesKey("qore_smart_canvas_auto_optimize")
    val CacheLimitMiBKey = intPreferencesKey("qore_smart_canvas_cache_limit_mib")

    const val DefaultEnabled = true
    const val DefaultDurationMode = "AUTO"
    const val DefaultQualityMode = "AUTO"
    const val DefaultSyncWithTrack = false
    const val DefaultAutoOptimize = true
    const val DefaultCacheLimitMiB = 200

    val AllowedCacheLimitsMiB: List<Int> = listOf(100, 200, 500, 1024)

    fun readSnapshot(context: Context): QoreSmartCanvasConfig = runCatching {
        val ds = context.applicationContext.dataStore
        QoreSmartCanvasConfig(
            enabled = ds[EnabledKey] ?: DefaultEnabled,
            durationMode = QoreSmartCanvasDurationMode.fromStored(ds[DurationModeKey] ?: DefaultDurationMode),
            qualityMode = QoreSmartCanvasQualityMode.fromStored(ds[QualityModeKey] ?: DefaultQualityMode),
            syncWithTrack = ds[SyncWithTrackKey] ?: DefaultSyncWithTrack,
            autoOptimize = ds[AutoOptimizeKey] ?: DefaultAutoOptimize,
            cacheLimitMiB = QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(ds[CacheLimitMiBKey] ?: DefaultCacheLimitMiB),
        )
    }.getOrDefault(QoreSmartCanvasConfig())
}
