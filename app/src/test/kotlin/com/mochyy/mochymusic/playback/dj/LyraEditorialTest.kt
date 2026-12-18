package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class LyraEditorialTest {
    private val song = FmContextSnapshot("abc", "Amanecer", "Luna")

    @Test fun openingRotatesAndPreservesTheTrack() {
        val lines = List(4) {
            LyraVoiceComposer.opening(LyraSpeechKind.SURPRISE, song.title, "Luna", "Horizonte")
        }
        assertEquals(4, lines.distinct().size)
        assertTrue(lines.all { "Amanecer" in it && "Luna" in it })
        assertEquals(1, lines.count { "Horizonte" in it })
    }

    @Test fun openingNeverSpeaksMarkupOrUrls() {
        repeat(4) {
            val line = LyraVoiceComposer.opening(LyraSpeechKind.SONG, "Sol", "[noise]", "https://invalid")
            assertTrue("Sol" in line)
            assertFalse("noise" in line || "https" in line)
        }
    }

    @Test fun musicBrainzFallbackUsesCheckedTagsOnly() {
        val tags = listOf("https://invalid", "[noise]", "bachata", "salsa", "rock")
        val snapshot = song.withRecordingGenres(tags)
        assertEquals(FmValue("Bachata, Salsa", "MusicBrainz"), snapshot.genre)
        assertNull(song.withRecordingGenres(listOf("123", "<b>rock")).genre)
        val fact = FmContextEngine().select(snapshot, setOf(FmContextKind.GENRE))!!
        assertEquals("MusicBrainz", fact.source)
        assertTrue("Bachata" in fact.text)
    }

    @Test fun wikipediaFactsTakePriorityOverFallback() {
        val wiki = song.copy(genre = FmValue("Bachata", "Wikipedia"))
        assertEquals(wiki, wiki.withRecordingGenres(listOf("pop")))
    }

    @Test fun dateAndYearMustComeFromSameSource() {
        val dated = song.copy(year = FmValue("2024", "Wikipedia"), releaseDate = FmValue("2024-04-05", "Wikipedia"))
        val engine = FmContextEngine()
        val onlyDates = setOf(FmContextKind.TRACK)
        val fact = engine.select(dated, onlyDates)!!
        assertTrue("el 5 de abril de 2024" in fact.text)
        val conflict = dated.copy(releaseDate = FmValue("2024-04-05", "Otro catálogo"))
        assertFalse("abril" in engine.select(conflict, onlyDates)!!.text)
    }

    @Test fun editorialChangesOnlyAfterConsumptionAndRespectsMemory() {
        val engine = FmContextEngine()
        val album = setOf(FmContextKind.ALBUM)
        val first = song.copy(album = FmValue("Uno", "Biblioteca"))
        val claim = engine.select(first, album)!!
        assertEquals(claim, engine.select(first, album))
        engine.consume(claim)
        assertNull(engine.select(first, album))
        val second = first.copy(album = FmValue("Dos", "Biblioteca"))
        assertNotEquals(claim.text.replace("Uno", "Dos"), engine.select(second, album)!!.text)
    }
}
