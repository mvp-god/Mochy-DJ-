package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.catalog.CatalogHintPolicy
import com.mochyy.mochymusic.module.catalog.CatalogArtistRef
import com.mochyy.mochymusic.module.catalog.CatalogAlbumRef
import com.mochyy.mochymusic.module.catalog.SongItem
import org.junit.Assert.*
import org.junit.Test

class CatalogRadioReserveTest {
    private val row = CatalogHintPolicy.Row("Mía","Eddie Santiago")
    private val song = SongItem("a","Mia",listOf(CatalogArtistRef("Eddie Santiago")),
        album=CatalogAlbumRef("Album","album"),duration=240,thumbnail="",musicVideoType="MUSIC_VIDEO_TYPE_ATV")
    @Test fun acceptsNativeExactArtistAndTitle() = assertTrue(CatalogRadioReserve.matches(row,song))
    @Test fun rejectsWrongArtist() = assertFalse(CatalogRadioReserve.matches(row,song.copy(artists=listOf(CatalogArtistRef("Other")))))
    @Test fun rejectsVideoAndUnknownType() {
        assertFalse(CatalogRadioReserve.matches(row,song.copy(musicVideoType="MUSIC_VIDEO_TYPE_OMV")))
        assertFalse(CatalogRadioReserve.matches(row,song.copy(musicVideoType=null)))
    }
    @Test fun rejectsAlternateAndMissingAlbum() {
        assertFalse(CatalogRadioReserve.matches(row,song.copy(title="Mia (Cover)")))
        assertFalse(CatalogRadioReserve.matches(row,song.copy(album=null)))
        assertFalse(CatalogRadioReserve.matches(row,song.copy(album=CatalogAlbumRef("Live in Lima","live"))))
    }
}
