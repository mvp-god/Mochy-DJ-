package com.mochyy.mochymusic.playback.voice

import com.mochyy.mochymusic.models.MediaMetadata
import org.junit.Assert.*
import org.junit.Test

class LyraCommandsTest {
    @Test fun spanishSurprise() { assertEquals(LyraRequest.Surprise, LyraCommands.parse("Lyra, sorpréndeme")) }
    @Test fun discovery() { assertEquals(LyraRequest.Discover, LyraCommands.parse("Recomiéndame algo nuevo")) }
    @Test fun artist() { assertEquals(LyraRequest.Native("Romeo Santos", LyraRequest.Kind.Artist), LyraCommands.parse("Pon canciones de Romeo Santos")) }
    @Test fun favorites() { assertEquals(LyraRequest.Native("", LyraRequest.Kind.Favorites), LyraCommands.parse("Pon mis canciones favoritas")) }
    @Test fun searchPreservesWords() { assertEquals(LyraRequest.Native("A Little Respect"), LyraCommands.parse("Pon A Little Respect")) }
    @Test fun blankDoesNotPlay() { assertNull(LyraCommands.parse(" ")) }
    @Test fun filtersDuplicateCurrentAndRejected() {
        fun song(id: String, explicit: Boolean = false, video: Boolean = false) = MediaMetadata(id, id, emptyList(), 90, explicit = explicit, musicVideoType = if (video) "MUSIC_VIDEO_TYPE_OMV" else null)
        val chosen = LyraHomePicks.select(listOf(song("current"), song("blocked"), song("explicit", explicit = true), song("video", video = true), song("ok"), song("ok")), "current", true, true, { it.id == "blocked" })
        assertEquals(listOf("ok"), chosen.map { it.id })
    }
}
