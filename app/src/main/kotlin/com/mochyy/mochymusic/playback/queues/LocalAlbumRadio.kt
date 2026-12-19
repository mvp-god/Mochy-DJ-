// LocalAlbumRadio.kt

package com.mochyy.mochymusic.playback.queues

import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.module.catalog.WatchEndpoint
import com.mochyy.mochymusic.db.entities.AlbumWithSongs
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext

/** Imported albums are already complete, and their IDs do not exist in the online catalog. */
internal fun albumPlaybackQueue(album: AlbumWithSongs, startIndex: Int = 0): Queue =
    if (album.album.isLocal) {
        ListQueue(
            title = album.album.title,
            items = album.songs.map { it.toMediaItem() },
            startIndex = startIndex,
            restrictAutoplay = true,
        )
    } else {
        LocalAlbumRadio(album, startIndex)
    }

class LocalAlbumRadio(
    private val albumWithSongs: AlbumWithSongs,
    private val startIndex: Int = 0,
) : Queue {
    override val preloadItem: MediaMetadata? = null
    override val continuesAsRadio = !albumWithSongs.album.isLocal

    private lateinit var playlistId: String
    private val endpoint: WatchEndpoint
        get() = WatchEndpoint(
            playlistId = playlistId
        )

    private var continuation: String? = null
    private var firstTimeLoaded: Boolean = false

    override suspend fun getInitialStatus(): Queue.Status = withContext(IO) {
        Queue.Status(
            title = albumWithSongs.album.title,
            items = albumWithSongs.songs.map { it.toMediaItem() },
            mediaItemIndex = startIndex
        )
    }

    override fun hasNextPage(): Boolean = !albumWithSongs.album.isLocal && (!firstTimeLoaded || continuation != null)

    override suspend fun nextPage(): List<MediaItem> = withContext(IO) {
        // Protect callers that build this radio directly with a local album.
        if (albumWithSongs.album.isLocal) return@withContext emptyList()
        if (!firstTimeLoaded) {
            playlistId = CatalogBackend.album(albumWithSongs.album.id).getOrThrow().album.playlistId
            val nextResult = CatalogBackend.next(endpoint, continuation).getOrThrow()
            continuation = nextResult.continuation
            firstTimeLoaded = true
            return@withContext nextResult.items
                .drop(albumWithSongs.songs.size)
                .map { it.toMediaItem() }
        }
        val nextResult = CatalogBackend.next(endpoint, continuation).getOrThrow()
        continuation = nextResult.continuation
        nextResult.items.map { it.toMediaItem() }
    }
}
