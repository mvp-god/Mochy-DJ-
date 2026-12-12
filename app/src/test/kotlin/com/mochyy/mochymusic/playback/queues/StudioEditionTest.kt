package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class StudioEditionTest {
    @Test fun officialVideoSuffixCanMatchAlbumTrack() {
        assertTrue(StudioEditionResolver.exact("Tema (Official Music Video)", listOf("José"), 205, "Tema", listOf("José"), 201))
    }
    @Test fun rejectsRemixWrongArtistAndDuration() {
        assertFalse(StudioEditionResolver.exact("Tema (Remix)", listOf("A"), 200, "Tema", listOf("A"), 200))
        assertFalse(StudioEditionResolver.exact("Tema", listOf("A"), 200, "Tema", listOf("B"), 200))
        assertFalse(StudioEditionResolver.exact("Tema", listOf("A"), 200, "Tema", listOf("A"), 220))
        assertFalse(StudioEditionResolver.exact("Tema", listOf("A"), -1, "Tema", listOf("A"), 200))
    }
    @Test fun collaborationsRequireAllArtists() {
        assertFalse(StudioEditionResolver.exact("Tema", listOf("A","B"), 200, "Tema", listOf("A"), 200))
        assertTrue(StudioEditionResolver.exact("Tema", listOf("A","B"), 200, "Tema", listOf("B","A"), 200))
    }
}
