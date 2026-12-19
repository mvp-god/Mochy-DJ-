package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.db.entities.AlbumEntity
import com.mochyy.mochymusic.db.entities.AlbumWithSongs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAlbumPlaybackTest {
    private fun album(local: Boolean) = AlbumWithSongs(
        album = AlbumEntity(
            id = if (local) "LOCAL_ALBUM_test" else "MPREtest",
            title = "Album",
            songCount = 0,
            duration = 0,
            isLocal = local,
        ),
        artists = emptyList(),
        songs = emptyList(),
    )

    @Test
    fun `local album uses finite file queue rather than catalog radio`() {
        val queue = albumPlaybackQueue(album(true))
        assertTrue(queue is ListQueue)
        assertTrue((queue as ListQueue).restrictAutoplay)
        assertFalse(queue.hasNextPage())
        assertFalse(queue.continuesAsRadio)
        val status = runBlocking { queue.getInitialStatus() }
        assertEquals("Album", status.title)
        assertTrue(status.items.isEmpty())
    }

    @Test
    fun `online albums retain their existing radio continuation`() {
        val queue = albumPlaybackQueue(album(false))
        assertTrue(queue is LocalAlbumRadio)
        assertTrue(queue.continuesAsRadio)
        assertTrue(queue.hasNextPage())
    }

    @Test
    fun `direct local album radio cannot request a catalog page`() {
        val queue = LocalAlbumRadio(album(true))
        assertFalse(queue.continuesAsRadio)
        assertFalse(queue.hasNextPage())
        assertTrue(runBlocking { queue.nextPage() }.isEmpty())
    }
}
