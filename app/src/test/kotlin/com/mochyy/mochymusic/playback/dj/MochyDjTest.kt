package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class MochyDjTest {
    @Test fun announcementOncePerQueueEntry() {
        val gate = DjAnnouncementGate()
        assertTrue(gate.observe("a"))
        assertTrue(gate.canStart(0,0))
        gate.started(0)
        assertFalse(gate.canStart(2000,0))
        gate.observe("b")
        assertTrue(gate.canStart(2000,0))
    }
    @Test fun failedSpeechRetriesAndStops() {
        val gate = DjAnnouncementGate()
        gate.observe("a")
        gate.failed(0)
        assertFalse(gate.canStart(2000,0))
        assertTrue(gate.canStart(3000,0))
        gate.failed(3000); gate.failed(9000)
        assertTrue(gate.exhausted())
    }
    @Test fun phraseRotationAndTime() {
        val cycle = PhraseCycle(listOf("Uno","Dos","Tres")) { 0 }
        val (first,used) = cycle.next(emptySet(),-1)
        assertNotEquals(first,cycle.next(used,first).first)
        assertTrue(cycle.message(first,"Tema","Artista","12:00").contains("12:00"))
    }
    @Test fun providerMigration() {
        assertEquals("fish",DjVoice.supportedProvider("old",true))
        assertEquals("fish",DjVoice.supportedProvider("old",false))
        assertEquals("fish",DjVoice.supportedProvider("android",false))
        assertEquals("android",DjVoice.supportedProvider("android",true))
        assertEquals(.2f,DjVoice.musicGain(25),.0001f)
        assertEquals(.1f,DjVoice.musicGain(10),.0001f)
        assertEquals(0f,DjVoice.musicGain(0),.0001f)
    }
}
