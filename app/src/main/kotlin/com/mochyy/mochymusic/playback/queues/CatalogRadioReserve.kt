package com.mochyy.mochymusic.playback.queues

import android.content.Context
import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.catalog.CatalogHintPolicy
import com.mochyy.mochymusic.catalog.LocalMetadataCatalog
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.utils.OfflineMode
import com.mochyy.mochymusic.viewmodels.SearchQuality
import kotlinx.coroutines.*

/** An optional, same-artist reserve, not a genre recommender or a recording verifier.
 * Only fresh native ATV candidates can enter the queue. */
internal object CatalogRadioReserve {
    fun matches(row: CatalogHintPolicy.Row, song: SongItem): Boolean =
        StudioEditionPolicy.verifiedAudio(song.musicVideoType, song.title) &&
            song.album != null &&
            SearchQuality.words(row.title) == SearchQuality.words(song.title) &&
            song.artists.any { SearchQuality.words(it.name) == SearchQuality.words(row.artist) } &&
            !SearchQuality.alternate(song.title, "") &&
            !SearchQuality.alternate(song.album?.name.orEmpty(), "")

    suspend fun next(context: Context, seed: MediaMetadata?): List<MediaItem> {
        if (seed == null || OfflineMode.isOn || seed.id.startsWith("LOCAL_") || seed.id.startsWith("svc:"))
            return emptyList()
        val provider = CatalogBackend.activeModuleId ?: return emptyList()
        val artist = seed.artists.firstOrNull()?.name ?: return emptyList()
        return try {
            withTimeoutOrNull(1800L) {
                val hints = withContext(Dispatchers.IO) { LocalMetadataCatalog.radioHints(context, seed.title, artist) }
                if (hints.isEmpty()) return@withTimeoutOrNull emptyList()
                val found = coroutineScope {
                    hints.take(2).map { row -> async(Dispatchers.IO) {
                        val songs = CatalogBackend.search(row.title + " " + row.artist, SearchFilter.FILTER_SONG)
                            .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
                        songs.firstOrNull { it.id != seed.id && matches(row,it) }
                    } }.awaitAll()
                }
                if (CatalogBackend.activeModuleId != provider || OfflineMode.isOn) emptyList()
                else found.filterNotNull().distinctBy { it.id }.map { it.toMediaItem() }
            }.orEmpty()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    }
}
