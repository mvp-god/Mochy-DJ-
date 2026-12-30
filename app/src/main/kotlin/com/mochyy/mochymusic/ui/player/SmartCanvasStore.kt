package com.mochyy.mochymusic.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.MessageDigest

internal val SmartCanvasAutoPreferenceKey = stringPreferencesKey("hiqore_smart_canvas_auto_preference")
internal val SmartCanvasEnabledKey = booleanPreferencesKey("hiqore_smart_canvas_enabled")
internal val SmartCanvasHighQualityKey = booleanPreferencesKey("hiqore_smart_canvas_1080")
internal val SmartCanvasDurationSecondsKey = intPreferencesKey("hiqore_smart_canvas_duration_sec")

internal data class SmartCanvasSource(
    val trackId: String, val url: String, val mime: String, val durationMs: Long,
    val width: Int, val height: Int
) {
    val identity: String = SmartCanvasStore.fingerprint(url)
}

/** Local, exact visual identity, independent of audio and of the full-video mode. */
internal object SmartCanvasStore {
    var revision by mutableIntStateOf(0)
        private set

    fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun prefs(context: Context) = context.getSharedPreferences("smart_canvas_selection", Context.MODE_PRIVATE)
    private fun key(trackId: String) = fingerprint(trackId)

    fun load(
        context: Context,
        source: SmartCanvasSource,
        requestedMs: Long = SmartCanvasPolicy.DurationMs,
    ): SmartCanvasPolicy.Clip? {
        val parts = prefs(context).getString(key(source.trackId), null)?.split(':') ?: return null
        if (parts.size !in 3..4) return null
        val duration = parts[1].toLongOrNull() ?: return null
        val start = parts[2].toLongOrNull() ?: return null
        val storedReq = parts.getOrNull(3)?.toLongOrNull() ?: SmartCanvasPolicy.DurationMs
        return SmartCanvasPolicy.restore(
            SmartCanvasPolicy.Choice(parts[0], duration, start, storedReq),
            source.identity,
            source.durationMs,
            requestedMs,
        )
    }

    fun invalidateIncompatible(context: Context, source: SmartCanvasSource) {
        if (prefs(context).contains(key(source.trackId)) && load(context, source) == null) reset(context, source.trackId)
    }

    fun save(
        context: Context,
        source: SmartCanvasSource,
        startMs: Long,
        requestedMs: Long = SmartCanvasPolicy.DurationMs,
    ) {
        val clip = SmartCanvasPolicy.clip(source.durationMs, startMs, requestedMs) ?: return
        prefs(context).edit()
            .putString(key(source.trackId), "${source.identity}:${source.durationMs}:${clip.startMs}:${requestedMs}")
            .apply()
        revision++
    }

    // A selected video's stable ID is not its temporary signed stream URL.
    // Three slots per song, replacing the slot only when the user saves another source.
    private fun videoKey(trackId: String, requestedMs: Long) = "video:" + fingerprint("$trackId|$requestedMs")

    fun manualVideoStart(context: Context, video: SongVideo, requestedMs: Long): Long? {
        val duration = video.streams.durationMs
        val parts = prefs(context).getString(videoKey(video.songId, requestedMs), null)?.split(':')
        val identity = fingerprint(video.videoId)
        return parts?.takeIf { it.size == 3 && it[0] == identity && it[1].toLongOrNull() == duration }
            ?.get(2)?.toLongOrNull()
    }

    fun videoClip(context: Context, video: SongVideo, requestedMs: Long): SmartCanvasPolicy.Clip? =
        SmartCanvasPolicy.videoClip(video.streams.durationMs, requestedMs, manualVideoStart(context, video, requestedMs))

    fun saveVideo(context: Context, video: SongVideo, requestedMs: Long, startMs: Long) {
        val clip = SmartCanvasPolicy.videoClip(video.streams.durationMs, requestedMs, startMs) ?: return
        val identity = fingerprint(video.videoId)
        prefs(context).edit().putString(videoKey(video.songId, requestedMs),
            "$identity:${video.streams.durationMs}:${clip.startMs}").apply()
        revision++
    }

    fun resetVideo(context: Context, video: SongVideo, requestedMs: Long) {
        prefs(context).edit().remove(videoKey(video.songId, requestedMs)).apply()
        revision++
    }

    fun reset(context: Context, trackId: String) {
        prefs(context).edit().remove(key(trackId)).apply()
        revision++
    }
}

internal object SmartCanvasPreview {
    var source by mutableStateOf<SmartCanvasSource?>(null)
    var active by mutableStateOf(false)
    var automaticClip by mutableStateOf<Pair<SmartCanvasSource, SmartCanvasPolicy.Clip>?>(null)
}
