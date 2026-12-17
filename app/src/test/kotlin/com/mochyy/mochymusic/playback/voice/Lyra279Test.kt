package com.mochyy.mochymusic.playback.voice

import com.mochyy.mochymusic.playback.dj.LyraVoiceComposer
import org.junit.Assert.*
import org.junit.Test

class Lyra279Test {
    @Test fun uppercaseExclusiveArtist() {
        assertEquals(LyraRequest.Native("Romeo Santos", LyraRequest.Kind.Artist, true), LyraCommands.parse("SOLO CANCIONES DE Romeo Santos"))
    }
    @Test fun surpriseGenre() {
        assertEquals(LyraRequest.Native("Bachata", LyraRequest.Kind.Genre), LyraCommands.parse("SORPRÉNDEME CON Bachata"))
    }
    @Test fun unrelatedGenreRejected() {
        assertFalse(LyraContextPolicy.matchesGenre("bachata", listOf("salsa", "rock")))
    }
    @Test fun unknownGenreRejected() {
        assertFalse(LyraContextPolicy.matchesGenre("bachata", emptyList()))
    }
    @Test fun chichaDoesNotMeanGenericCumbia() {
        assertTrue(LyraContextPolicy.matchesGenre("Chicha", listOf("chicha peruana")))
        assertFalse(LyraContextPolicy.matchesGenre("Chicha", listOf("cumbia")))
    }
    @Test fun manualClockPreserved() {
        assertEquals("radio", LyraVoiceComposer.clockStyle("radio", "radio", 0))
    }
    @Test fun adaptiveClockAvoidsPrevious() {
        for (style in listOf("minimal", "radio", "expressive")) {
            for (draw in -3..3) assertNotEquals(style, LyraVoiceComposer.clockStyle("adaptive", style, draw))
        }
    }
    @Test fun relatedArtistRequiresUniqueDominantGenre() {
        assertEquals("bachata", LyraContextPolicy.dominantGenre(listOf(listOf("bachata"), listOf("bachata", "pop"), listOf("salsa"))))
        assertNull(LyraContextPolicy.dominantGenre(listOf(listOf("bachata"), listOf("salsa"))))
        assertNull(LyraContextPolicy.dominantGenre(listOf(listOf("latin"), emptyList())))
    }
}
