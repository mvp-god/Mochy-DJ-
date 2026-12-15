package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.catalog.MusicIdentity
import com.mochyy.mochymusic.catalog.RecordingIdentity
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.*
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Keep the native ranking, resolve only the recording's edition. Bounded provider-scoped memory cache. */
internal class StudioEditionResolver {
    private data class Cached(val at: Long, val item: MediaItem?)
    private val cache = LinkedHashMap<String,Cached>(64, .75f, true)
    fun shouldTry(provider: String, id: String, now: Long): Boolean = synchronized(cache) {
        cache["$provider|$id"]?.let { now - it.at >= 600_000L } ?: true
    }

    suspend fun resolve(provider: String, seed: MediaMetadata): MediaItem? {
        if (seed.duration <= 0 || seed.artists.isEmpty() || OfflineMode.isOn ||
            CatalogBackend.activeModuleId != provider) return null
        val key = "$provider|" + seed.id
        val now = SystemClock.elapsedRealtime()
        val cached = synchronized(cache) {
            cache[key]?.takeIf { now - it.at in 0L..(if (it.item != null) 1_800_000L else 60_000L) }
        }
        if (cached != null) return cached.item
        val found = try {
            withTimeoutOrNull(4500L) {
                withContext(Dispatchers.IO) {
                    val title = StudioEditionPolicy.cleanTitle(seed.title)
                    val result = CatalogBackend.search(title + " " + seed.artists.joinToString(" ") { it.name },
                        SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
                    if (CatalogBackend.activeModuleId != provider || OfflineMode.isOn) return@withContext null
                    result.firstOrNull { s ->
                        s.id != seed.id && StudioEditionPolicy.verifiedAudio(s.musicVideoType, s.title) &&
                            s.album != null && s.explicit == seed.explicit &&
                            equivalent(
                                RecordingIdentity(seed.title, seed.artists.map { it.name }, seed.duration, album = seed.album?.title),
                                RecordingIdentity(s.title, s.artists.map { it.name }, s.duration, album = s.album?.name)
                            ) &&
                            (seed.artists.mapNotNull { it.id }.isEmpty() || s.artists.mapNotNull { it.id }.isEmpty() ||
                                seed.artists.mapNotNull { it.id }.toSet() == s.artists.mapNotNull { it.id }.toSet())
                    }?.toMediaItem()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        synchronized(cache) {
            cache[key] = Cached(SystemClock.elapsedRealtime(), found)
            while (cache.size > 256) cache.remove(cache.keys.first())
        }
        return found
    }

    /** No search for already verified audio. Preserve order; at most six searches, three concurrent,
     * and a single time budget. Strict never falls back to a rejected or unidentified video. */
    suspend fun prepare(rows: List<MediaItem>, provider: String?, mode: StudioEditionMode,
                        budget: PlaybackWorkBudget.Budget = PlaybackWorkBudget.policy(0,false)): List<MediaItem> {
        if (mode == StudioEditionMode.NATIVE || rows.isEmpty()) return rows
        val replacements = mutableMapOf<String, MediaItem>()
        val candidates = rows.mapNotNull { it.metadata }.distinctBy { it.id }.filter {
            StudioEditionPolicy.shouldResolve(mode, it.musicVideoType, it.title) &&
                it.duration > 0 && it.artists.isNotEmpty()
        }
        if (provider != null && !OfflineMode.isOn) {
            val now = SystemClock.elapsedRealtime()
            val missing = candidates.filter { seed ->
                val cached = synchronized(cache) {
                    cache["$provider|" + seed.id]?.takeIf { now - it.at in 0L..(if (it.item != null) 1_800_000L else 60_000L) }
                }
                cached?.item?.let { replacements[seed.id] = it }
                cached == null
            }
            withTimeoutOrNull(7000L) {
                for (group in missing.take(budget.studioSearches).chunked(budget.parallelSearches)) {
                    val resolved = coroutineScope {
                        group.map { seed -> async { seed.id to resolve(provider, seed) } }.awaitAll()
                    }
                    resolved.forEach { (id, item) -> if (item != null) replacements[id] = item }
                }
            }
            if (CatalogBackend.activeModuleId != provider || OfflineMode.isOn) replacements.clear()
        }
        return rows.mapNotNull { row ->
            val seed = row.metadata
            val replacement = seed?.let { replacements[it.id] }
            replacement ?: row.takeIf {
                StudioEditionPolicy.mayKeepOriginal(mode, seed?.musicVideoType, seed?.title.orEmpty())
            }
        }.distinctBy { it.mediaId }
    }

    companion object {
        fun mode(context: Context): StudioEditionMode =
            StudioEditionMode.from(AdaptiveRadio.prefs(context).getString("studioEditionMode", null))
        fun enabled(context: Context): Boolean = mode(context) != StudioEditionMode.NATIVE
        private fun normalized(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        // Provider ATV evidence is still required by the caller. This only checks identity.
        fun equivalent(source: RecordingIdentity, target: RecordingIdentity): Boolean =
            MusicIdentity.same(source.copy(title = StudioEditionPolicy.cleanTitle(source.title)), target)
        fun exact(sourceTitle: String, sourceArtists: List<String>, sourceSeconds: Int,
                  targetTitle: String, targetArtists: List<String>, targetSeconds: Int): Boolean {
            val source = normalized(StudioEditionPolicy.cleanTitle(sourceTitle))
            val target = normalized(targetTitle)
            val sa = sourceArtists.map(::normalized).filter { it.isNotBlank() }.toSet()
            val ta = targetArtists.map(::normalized).filter { it.isNotBlank() }.toSet()
            return source.isNotEmpty() && source == target && sa.isNotEmpty() && sa == ta &&
                sourceSeconds > 0 && targetSeconds > 0 && abs(sourceSeconds.toLong() - targetSeconds) <= 8L
        }
    }
}
