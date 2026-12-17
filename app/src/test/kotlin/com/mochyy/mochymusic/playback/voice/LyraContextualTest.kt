package com.mochyy.mochymusic.playback.voice
import org.junit.Assert.assertEquals
import org.junit.Test
class LyraContextualTest {
 @Test fun artistRequest() { assertEquals(LyraRequest.Native("Romeo Santos", LyraRequest.Kind.Artist), LyraCommands.parse("Reproduce algo de Romeo Santos")) }
 @Test fun regionalGenre() { assertEquals(LyraRequest.Native("Chicha", LyraRequest.Kind.Genre), LyraCommands.parse("Reproduce algo de Chicha")) }
}
