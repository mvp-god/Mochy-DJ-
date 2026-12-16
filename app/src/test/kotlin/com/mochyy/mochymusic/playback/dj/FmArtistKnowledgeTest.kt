package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmArtistKnowledgeTest {
    @Test fun variedSessionsCanUseVerifiedArtistAfterFirstTrack() {
        assertFalse(FmArtistPolicy.eligible(0,0)); assertFalse(FmArtistPolicy.eligible(1,0))
        assertTrue(FmArtistPolicy.eligible(1,1)); assertTrue(FmArtistPolicy.maySpeak(1,1))
        assertTrue(FmArtistPolicy.maySpeak(7,3))
    }
    @Test fun singleRecordingRequiresUnambiguousArtist() {
        assertNull(FmArtistPolicy.verifiedArtist(emptySet(),null))
        assertNull(FmArtistPolicy.verifiedArtist(setOf("a","b"),null))
        assertEquals("a",FmArtistPolicy.verifiedArtist(setOf("a"),null))
    }
    @Test fun secondRecordingMustCorroborateIdentity() {
        assertNull(FmArtistPolicy.verifiedArtist(setOf("a"),setOf("b")))
        assertEquals("a",FmArtistPolicy.verifiedArtist(setOf("a","b"),setOf("a")))
    }
    @Test fun skippedSongsDoNotCount() {
        assertFalse(FmArtistPolicy.qualified(1000,200)); assertTrue(FmArtistPolicy.qualified(30000,200))
        assertTrue(FmArtistPolicy.qualified(10000,20)); assertFalse(FmArtistPolicy.qualified(9999,20))
    }
    @Test fun ambiguousIdentityRejected() {
        assertNull(FmArtistPolicy.commonArtist(setOf("a","b"),setOf("a","b")))
        assertNull(FmArtistPolicy.commonArtist(setOf("a"),setOf("b")))
        assertEquals("b",FmArtistPolicy.commonArtist(setOf("a","b"),setOf("b","c")))
    }
    @Test fun bandIsNeverDescribedAsPerson() {
        val f=FmArtistPolicy.fact("Grupo","Group","Lima","1990")
        assertEquals(2,f.size); assertTrue(f.all { it.first.startsWith("formation") })
        assertTrue(f.none { it.second.contains("nació") })
    }
    @Test fun personUsesExplicitBirthAreaAndDate() {
        val f=FmArtistPolicy.fact("Artista","Person","Lima","1990-03-10")
        assertEquals(setOf("birth-place","birth-date"),f.map { it.first }.toSet())
    }
    @Test fun unknownTypeAndMissingFactsAreSilent() {
        assertTrue(FmArtistPolicy.fact("Artista","Other","Lima","1990").isEmpty())
        assertTrue(FmArtistPolicy.fact("Artista","Person",null,"").isEmpty())
    }
    @Test fun identityNormalizationDoesNotMergeDifferentNames() {
        assertEquals(FmArtistPolicy.normalized("Éddie Santiago"),FmArtistPolicy.normalized("Eddie Santiago"))
        assertNotEquals(FmArtistPolicy.normalized("Eddie"),FmArtistPolicy.normalized("Eddy"))
    }
}
