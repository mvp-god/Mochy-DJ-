package com.mochyy.mochymusic.playback.voice

import com.mochyy.mochymusic.models.MediaMetadata
import org.junit.Assert.*
import org.junit.Test

class LyraEvolutionCommandsTest {
    private fun song(id: String, artist: String) =
        MediaMetadata(id, id, listOf(MediaMetadata.Artist(artist, artist)), 180)

    @Test fun assistantVariantsPreserveTitleAndArtist() {
        val expected = LyraRequest.Native("One Dance Drake", LyraRequest.Kind.Song)
        assertEquals(expected, LyraCommands.parse("Play One Dance by Drake"))
        listOf("Reproduce", "Quiero escuchar", "Pon", "Toca", "Reprodúceme").forEach {
            assertEquals(expected, LyraCommands.parse("Lyra, $it One Dance de Drake, por favor"))
        }
    }

    @Test fun artistGenreAndFavoritesAreDistinct() {
        assertEquals(LyraRequest.Native("Shakira", LyraRequest.Kind.Artist), LyraCommands.parse("Play songs by Shakira"))
        assertEquals(LyraRequest.Native("Shakira", LyraRequest.Kind.Artist), LyraCommands.parse("Reproduce las canciones de Shakira"))
        assertEquals(LyraRequest.Native("bachata", LyraRequest.Kind.Genre), LyraCommands.parse("Quiero oír bachata"))
        assertEquals(LyraRequest.Native("", LyraRequest.Kind.Favorites), LyraCommands.parse("Reproduce mis canciones favoritas"))
        assertEquals(LyraRequest.Resume, LyraCommands.parse("Continúa con la reproducción"))
    }

    @Test fun onlyArtistDoesNotBroaden() {
        assertEquals(LyraRequest.Native("Aventura", LyraRequest.Kind.Artist, exclusive = true),
            LyraCommands.parse("Reproduce solo canciones de Aventura"))
    }

    @Test fun appendIsNotPlayback() {
        val expected = LyraQueueEdits.Edit(LyraQueueEdits.Action.Add, "One Dance de Drake")
        assertEquals(expected, LyraQueueEdits.parse("Agrega One Dance de Drake a la cola"))
        assertEquals(expected, LyraQueueEdits.parse("Lyra, añade a la lista One Dance de Drake"))
        assertNull(LyraQueueEdits.parse("Reproduce One Dance de Drake"))
        assertEquals("", LyraQueueEdits.parse("agrega")?.target)
    }

    @Test fun queueEditUsesVerifiedMatches() {
        val evidence = mapOf(5 to true, 6 to false, 7 to null)
        assertEquals(listOf(6), LyraQueueEdits.removals(LyraQueueEdits.Action.Keep, evidence))
        assertEquals(listOf(5), LyraQueueEdits.removals(LyraQueueEdits.Action.Remove, evidence))
        assertTrue(LyraQueueEdits.removals(LyraQueueEdits.Action.Add, evidence).isEmpty())
        assertTrue(LyraQueueEdits.removals(LyraQueueEdits.Action.Keep, mapOf(5 to false, 7 to null)).isEmpty())
    }

    @Test fun genreDoesNotGuessFromTitle() {
        val edit = LyraQueueEdits.parse("Conserva solo bachata")!!
        assertEquals(LyraQueueEdits.Action.Keep, edit.action)
        val genre = LyraCommands.parse("Reproduce ${edit.target}") as LyraRequest.Native
        val track = song("Bachata", "X")
        assertNull(LyraQueueEdits.matches(genre, track, emptyList()))
        assertEquals(false, LyraQueueEdits.matches(genre, track, listOf("salsa")))
        assertEquals(true, LyraQueueEdits.matches(genre, track, listOf("bachata")))
    }

    @Test fun removeArtistIgnoresPartialNames() {
        val edit = LyraQueueEdits.parse("Quita las canciones de Drake")!!
        assertEquals(LyraQueueEdits.Action.Remove, edit.action)
        val request = LyraCommands.parse("Reproduce ${edit.target}") as LyraRequest.Native
        assertEquals(false, LyraQueueEdits.matches(request, song("Title", "Drake Bell"), emptyList()))
        assertEquals(true, LyraQueueEdits.matches(request, song("Title", "Drake"), emptyList()))
    }

    @Test fun listeningMemoryKeepsDiscoveryAndAvoidsOverplayedTracks() {
        val repeated = song("1", "A")
        val unknown = song("2", "B")
        val familiar = song("3", "A")
        val input = listOf(repeated, unknown, familiar)
        assertEquals(input, LyraHomePicks.rank(input, emptyList()))
        assertEquals(listOf(familiar, unknown, repeated), LyraHomePicks.rank(input, listOf(repeated)))
    }
}
