package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.catalog.RecordingIdentity
import com.mochyy.mochymusic.module.catalog.CatalogArtistRef
import com.mochyy.mochymusic.module.catalog.SongItem
import org.junit.Assert.*
import org.junit.Test

class LearnedRadioReserveTest {
    private val song = SongItem("a","Tema",listOf(CatalogArtistRef("Artist")),duration=200,thumbnail="",musicVideoType="MUSIC_VIDEO_TYPE_ATV")
    private val hint = LearnedRadioReserve.Hint("a",RecordingIdentity("Tema",listOf("Artist"),200))
    @Test fun freshIdentityAccepted() = assertEquals(listOf(song), LearnedRadioReserve.select(listOf(hint),listOf(song)))
    @Test fun unavailableIdRejected() = assertTrue(LearnedRadioReserve.select(listOf(hint),listOf(song.copy(id="b"))).isEmpty())
    @Test fun wrongArtistRejected() = assertTrue(LearnedRadioReserve.select(listOf(hint),listOf(song.copy(artists=listOf(CatalogArtistRef("Other"))))).isEmpty())
    @Test fun videoRejected() = assertTrue(LearnedRadioReserve.select(listOf(hint),listOf(song.copy(musicVideoType="MUSIC_VIDEO_TYPE_OMV"))).isEmpty())
    @Test fun duplicatesRemoved() = assertEquals(1,LearnedRadioReserve.select(listOf(hint,hint),listOf(song)).size)
}
