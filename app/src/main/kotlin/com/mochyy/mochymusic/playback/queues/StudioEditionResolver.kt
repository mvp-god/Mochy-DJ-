package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.module.catalog.WatchEndpoint
import kotlinx.coroutines.*
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** No re-ranking: replace one automatic video with an exact album audio edition, if any. */
internal class StudioEditionResolver {
    private val attempted = LinkedHashMap<String,Long>(64, .75f, true)
    fun shouldTry(provider: String, id: String, now: Long): Boolean =
        attempted["$provider|$id"]?.let { now - it >= 600_000L } ?: true

    suspend fun resolve(provider: String, seed: MediaMetadata): MediaItem? {
        val key = "$provider|${seed.id}"
        attempted[key] = SystemClock.elapsedRealtime()
        while (attempted.size > 256) attempted.remove(attempted.keys.first())
        if (!seed.isVideoSong || seed.duration <= 0 || seed.artists.isEmpty()) return null
        return try {
            withTimeoutOrNull(4500L) {
                withContext(Dispatchers.IO) {
                    val title = videoSuffix.replace(seed.title, "").trim()
                    val result = CatalogBackend.search(title + " " + seed.artists.joinToString(" ") { it.name },
                        SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
                    if (CatalogBackend.activeModuleId != provider) return@withContext null
                    result.firstOrNull { s ->
                        s.id != seed.id && s.musicVideoType == WatchEndpoint.MUSIC_VIDEO_TYPE_ATV &&
                            s.album != null && s.explicit == seed.explicit &&
                            exact(seed.title, seed.artists.map { it.name }, seed.duration,
                                s.title, s.artists.map { it.name }, s.duration ?: -1) &&
                            (seed.artists.mapNotNull { it.id }.isEmpty() || s.artists.mapNotNull { it.id }.isEmpty() ||
                                seed.artists.mapNotNull { it.id }.toSet() == s.artists.mapNotNull { it.id }.toSet())
                    }?.toMediaItem()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    companion object {
        fun enabled(context: Context): Boolean = AdaptiveRadio.prefs(context).getBoolean("preferStudio", true)
        // Strip only presentation suffixes; never strip live, remix, acoustic or version names.
        private val videoSuffix = Regex("(?i)\\s*(?:[\\[(](?:official (?:music )?video|video oficial|official video clip)[\\])]|[-–—]\\s*(?:official (?:music )?video|video oficial))\\s*$")
        private fun normalized(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        fun exact(sourceTitle: String, sourceArtists: List<String>, sourceSeconds: Int,
                  targetTitle: String, targetArtists: List<String>, targetSeconds: Int): Boolean {
            val source = normalized(videoSuffix.replace(sourceTitle, ""))
            val target = normalized(targetTitle)
            val sa = sourceArtists.map(::normalized).filter { it.isNotBlank() }.toSet()
            val ta = targetArtists.map(::normalized).filter { it.isNotBlank() }.toSet()
            return source.isNotEmpty() && source == target && sa.isNotEmpty() && sa == ta &&
                sourceSeconds > 0 && targetSeconds > 0 && abs(sourceSeconds.toLong() - targetSeconds) <= 8L
        }
    }
}
