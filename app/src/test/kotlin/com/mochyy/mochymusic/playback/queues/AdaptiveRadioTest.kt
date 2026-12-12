package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class AdaptiveRadioTest {
    @Test fun seedAndUnrelatedEditionsExcluded() {
        val rows = listOf(AdaptiveRadio.Track("Tema", "Artista", 99),
            AdaptiveRadio.Track("Otra (Cover)", "Artista", 99),
            AdaptiveRadio.Track("Baja", "Otro", 60),
            AdaptiveRadio.Track("Válida", "Artista", 83))
        assertEquals(listOf(rows.last()), AdaptiveRadio.select("Tema", "Artista", rows))
    }
    @Test fun deduplicationAndLimitPreserveProviderOrder() {
        val rows = (1..10).map { AdaptiveRadio.Track("Tema $it", "Artista", 90) }
        assertEquals(rows.take(6), AdaptiveRadio.select("Seed", "Other", rows + rows))
    }
    @Test fun accentInsensitiveButNotWrongArtist() {
        assertTrue(AdaptiveRadio.same("Canción", "José", "Cancion", "Jose"))
        assertFalse(AdaptiveRadio.same("Canción", "José", "Cancion", "Otro"))
        assertFalse(AdaptiveRadio.same("", "José", "", "José"))
    }
}
