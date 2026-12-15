package com.mochyy.mochymusic.playback.queues

import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.catalog.MusicIdentity
import com.mochyy.mochymusic.catalog.RecordingIdentity
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** No new tracking database. Reuse Mochy's persisted native relationships only
 * after the primary stack is exhausted; require fresh provider results. */
internal object LearnedRadioReserve {
    internal data class Hint(val id: String, val identity: RecordingIdentity)
    internal fun select(hints: List<Hint>, candidates: List<SongItem>): List<SongItem> {
        val fresh = candidates.associateBy { it.id }
        return hints.distinctBy { it.id }.mapNotNull { hint ->
            val item = fresh[hint.id] ?: return@mapNotNull null
            item.takeIf {
                StudioEditionPolicy.verifiedAudio(it.musicVideoType, it.title) &&
                    MusicIdentity.same(hint.identity, RecordingIdentity(it.title, it.artists.map { a -> a.name },
                        it.duration, album = it.album?.name))
            }
        }.take(8)
    }
    suspend fun next(database: MusicDatabase, seed: MediaMetadata?): List<MediaItem> {
        if (seed == null || seed.id.startsWith("LOCAL_") || seed.id.startsWith("svc:")) return emptyList()
        val provider = CatalogBackend.activeModuleId ?: return emptyList()
        return try {
            withTimeoutOrNull(1800L) {
                withContext(Dispatchers.IO) {
                    val stored = database.getSongById(seed.id) ?: return@withContext emptyList()
                    val source = RecordingIdentity(seed.title, seed.artists.map { it.name }, seed.duration, album = seed.album?.title)
                    val previous = RecordingIdentity(stored.title, stored.artists.map { it.name }, stored.song.duration, album = stored.song.albumName)
                    if (!MusicIdentity.same(source, previous)) return@withContext emptyList()
                    val hints = database.adaptiveRelatedHints(seed.id).filter {
                        !it.id.startsWith("LOCAL_") && !it.id.startsWith("svc:")
                    }.map { Hint(it.id, RecordingIdentity(it.title, it.artists.map { a -> a.name },
                        it.song.duration, album = it.song.albumName)) }
                        .distinctBy { it.id }.take(12)
                    if (hints.isEmpty() || CatalogBackend.activeModuleId != provider) return@withContext emptyList()
                    val candidates = CatalogBackend.queue(videoIds = hints.map { it.id }).getOrNull().orEmpty()
                    if (CatalogBackend.activeModuleId != provider || com.mochyy.mochymusic.utils.OfflineMode.isOn)
                        return@withContext emptyList()
                    select(hints, candidates).map { it.toMediaItem() }
                }
            }.orEmpty()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    }
}
