package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmContextMemoryTest {
    @Test fun semanticMemorySurvivesRecreation() {
        var saved=""
        val m=FmContextMemory(persist={saved=it})
        m.consume("album:artist:album")
        assertFalse(saved.contains("artist"))
        assertTrue(FmContextMemory(saved).contains("album:artist:album"))
        assertFalse(FmContextMemory(saved).contains("album:artist:other"))
    }
    @Test fun capacityBounded() {
        val m=FmContextMemory()
        repeat(257) { m.consume("fact-$it") }
        assertFalse(m.contains("fact-0")); assertTrue(m.contains("fact-256"))
    }
    @Test fun selectingDoesNotConsumeFact() {
        val m=FmContextMemory()
        val e=FmContextEngine({m.contains(it)},{m.consume(it)})
        val s=FmContextSnapshot("a","Tema","Artista",album=FmValue("Disco","Fuente"))
        val f=e.select(s,setOf(FmContextKind.ALBUM))!!
        assertEquals(f,e.select(s,setOf(FmContextKind.ALBUM)))
        e.consume(f); e.reset()
        assertNull(e.select(s,setOf(FmContextKind.ALBUM)))
    }
    @Test fun sameGeneralFactRotationForAllProfiles() {
        val e=FmPersonalityEngine { error("no assets") }
        assertEquals(1,FmPersonality.values().map { e.rotationKey(it,FmIntervention.FACT) }.toSet().size)
        assertEquals(6,FmPersonality.values().map { e.rotationKey(it,FmIntervention.SONG) }.toSet().size)
    }
}
