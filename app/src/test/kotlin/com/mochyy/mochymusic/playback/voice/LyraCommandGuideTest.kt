package com.mochyy.mochymusic.playback.voice

import org.junit.Assert.*
import org.junit.Test

class LyraCommandGuideTest {
    @Test fun examplesCoverActualExistingParsers() {
        for (example in LyraCommandGuide.examples) for (line in listOf(example.es,example.en)) {
            assertTrue(line,LyraCommandGuide.transport(line) != null || LyraQueueEdits.parse(line) != null ||
                LyraRefinementPolicy.parse(line) != null || LyraCommands.parse(line) != null)
        }
    }
    @Test fun explicitTransportDoesNotBecomeSearch() {
        assertEquals(LyraCommandGuide.Transport.Pause,LyraCommandGuide.transport("Lyra, pausa la música"))
        assertEquals(LyraCommandGuide.Transport.Next,LyraCommandGuide.transport("Siguiente canción"))
        assertEquals(LyraCommandGuide.Transport.Previous,LyraCommandGuide.transport("Previous song"))
        assertNull(LyraCommandGuide.transport("Reproduce Siguiente canción de Sol"))
    }
    @Test fun guideIncludesQueueAndDiscoveryExamples() {
        assertTrue(LyraCommandGuide.examples.any { LyraQueueEdits.parse(it.es)?.action == LyraQueueEdits.Action.Add })
        assertTrue(LyraCommandGuide.examples.any { LyraCommands.parse(it.es) == LyraRequest.Surprise })
        assertTrue(LyraCommandGuide.examples.any { LyraRefinementPolicy.parse(it.es) == "romantic" })
    }
}
