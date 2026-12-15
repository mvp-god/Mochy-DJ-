package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmPlaybackEntryTest {
    @Test fun initialQueueInsertionKeepsEntry() {
        val e=FmPlaybackEntry()
        val key=e.key("a")
        e.transition("a",true)
        assertEquals(key,e.key("a"))
        assertFalse(FmPlaybackEntry.shouldCancel("a","a",false,false))
    }
    @Test fun newSongChangesEntry() {
        val e=FmPlaybackEntry()
        val first=e.key("a")
        e.transition("b",true)
        assertNotEquals(first,e.key("b"))
        assertTrue(FmPlaybackEntry.shouldCancel("a","b",false,false))
    }
    @Test fun repeatedSongGetsNewEntry() {
        val e=FmPlaybackEntry()
        val first=e.key("a")
        e.transition("a",false)
        assertNotEquals(first,e.key("a"))
        assertTrue(FmPlaybackEntry.shouldCancel("a","a",false,true))
    }
    @Test fun explicitSeekStillCancels() = assertTrue(FmPlaybackEntry.shouldCancel("a","a",true,false))
    @Test fun newSessionCanAnnounceSameSongAgain() {
        val gate=DjAnnouncementGate()
        gate.observe("a")
        gate.started(100L)
        assertFalse(gate.canStart(200L,0L))
        gate.reset()
        gate.observe("a")
        assertTrue(gate.canStart(300L,60000L))
    }
}
