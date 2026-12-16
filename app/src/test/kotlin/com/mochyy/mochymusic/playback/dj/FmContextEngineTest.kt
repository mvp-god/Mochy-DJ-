package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmContextEngineTest {
    private val base = FmContextSnapshot("track", "Canción de prueba", "Artista de prueba",
        album = FmValue("Álbum de prueba", "Biblioteca"),
        year = FmValue("2015", "Wikipedia"), genre = FmValue("Pop", "Musixmatch"),
        writers = FmValue("Compositor", "Genius"), producers = FmValue("Productor", "Genius"),
        label = FmValue("Sello", "Wikipedia"))
    private val all = FmContextKind.values().toSet()

    @Test fun missingMetadataDoesNotInventFacts() {
        assertNull(FmContextEngine().select(FmContextSnapshot("x", "Tema", null), all))
    }
    @Test fun sourceAndYearComeFromMetadata() {
        val result = FmContextEngine().select(base, setOf(FmContextKind.TRACK))!!
        assertTrue(result.text.contains("2015"))
        assertEquals("Wikipedia", result.source)
    }
    @Test fun artistNameAloneIsNotABiographicalFact() {
        assertNull(FmContextEngine().select(base, setOf(FmContextKind.ARTIST)))
    }
    @Test fun categorySwitchesAreRespected() {
        assertNull(FmContextEngine().select(base, emptySet()))
        val result = FmContextEngine().select(base, setOf(FmContextKind.CREDITS))!!
        assertEquals(FmContextKind.CREDITS, result.kind)
        assertTrue(result.text.contains("Compositor"))
    }
    @Test fun doesNotConsumeBeforeSpeechStarts() {
        val engine = FmContextEngine()
        assertEquals(engine.select(base, all), engine.select(base, all))
    }
    @Test fun rotatesAcrossCategories() {
        val engine = FmContextEngine()
        val first = engine.select(base, all)!!
        engine.consume(first)
        assertEquals(FmContextKind.ALBUM, engine.select(base, all)!!.kind)
    }
    @Test fun avoidsRepeatingAlbumAcrossTracks() {
        val engine = FmContextEngine()
        val kinds = setOf(FmContextKind.ALBUM)
        engine.consume(engine.select(base, kinds)!!)
        assertNull(engine.select(base.copy(trackId = "other", title = "Otra canción"), kinds))
    }
    @Test fun rejectsUnusableValuesAndDates() {
        val engine = FmContextEngine()
        assertNull(engine.select(base.copy(year = FmValue("unknown", "Wiki")), setOf(FmContextKind.TRACK)))
        assertNull(engine.select(base.copy(genre = FmValue("https://example.org", "Wiki")), setOf(FmContextKind.GENRE)))
        assertNull(engine.select(base.copy(title = "<html>"), all))
    }
    @Test fun trackIdentityAndResetAreIndependent() {
        val engine = FmContextEngine()
        val kinds = setOf(FmContextKind.TRACK)
        engine.consume(engine.select(base, kinds)!!)
        assertNull(engine.select(base, kinds))
        assertNotNull(engine.select(base.copy(trackId = "next"), kinds))
        engine.reset()
        assertNotNull(engine.select(base, kinds))
    }
}
