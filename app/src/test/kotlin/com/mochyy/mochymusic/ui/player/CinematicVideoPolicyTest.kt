package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class CinematicVideoPolicyTest {
    private fun rank(title: String, official:Boolean=true, credit:String="Example Artist") =
        CinematicVideoPolicy.rank("Example Song",listOf("Example Artist"),title,listOf(credit),official)
    @Test fun officialIsFirst() { assertEquals(2,rank("Example Song (Official Music Video)")) }
    @Test fun relatedVisualizerIsSecond() { assertEquals(1,rank("Example Song (Official Visualizer)",false)) }
    @Test fun lyricVideoRejectedEvenIfTaggedOfficial() { assertNull(rank("Example Song (Official Lyric Video)")) }
    @Test fun coverAndKaraokeRejected() {
        assertNull(rank("Example Song (Cover)"))
        assertNull(rank("Example Song Karaoke"))
    }
    @Test fun unrelatedTitleOrArtistRejected() {
        assertNull(rank("Example Song II"))
        assertNull(rank("Example Song",credit="Other Artist"))
    }
    @Test fun unknownVideoNotAutomaticallyAccepted() { assertNull(rank("Example Song",false)) }
    @Test fun officialTitleWithMissingProviderFlagStillRecognized() {
        assertEquals(1, rank("Example Song (Official Music Video)", false))
        assertEquals(1, rank("Example Song (Official Performance Video)", false))
    }
}
