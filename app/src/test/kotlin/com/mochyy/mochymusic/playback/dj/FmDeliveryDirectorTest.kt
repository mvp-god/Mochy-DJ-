package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmDeliveryDirectorTest {
    @Test fun repeatedOpeningBlockedAcrossBanks() {
        val d=FmPhraseDiversity()
        d.consume("Seguimos con buena música. Suena:")
        assertEquals(setOf(0),d.blocked(listOf("Seguimos con buena música. Escucha:","Ahora presentamos otra canción:")))
    }
    @Test fun repeatedClosingBlockedAcrossKinds() {
        val d=FmPhraseDiversity()
        d.consume("El reloj nos marca la hora. {clock} Retomamos nuestra selección musical.")
        assertEquals(setOf(1),d.blocked(listOf("El reporte local. {data}","{data} Retomamos nuestra selección musical.")))
    }
    @Test fun persistedMemoryDoesNotContainContent() {
        var saved=""
        val d=FmPhraseDiversity(persist={saved=it})
        d.consume("La música tiene su espacio.")
        assertFalse(saved.contains("música"))
        assertEquals(setOf(0),FmPhraseDiversity(saved).blocked(listOf("La música tiene su espacio.")))
    }
    @Test fun newExclusionChangesUnheardPendingWithoutConsumingIt() {
        val r=FmPhraseRotation(draw={0})
        assertEquals(1,r.peek("song",3,setOf(0)))
        assertEquals(0,r.peek("song",3,setOf(1)))
        r.consume("song",3)
        assertEquals(2,r.peek("song",3,setOf(0,1)))
    }
    @Test fun exhaustedAlternativesStillSpeak() {
        val r=FmPhraseRotation(draw={0})
        assertEquals(0,r.peek("song",2,setOf(0,1)))
        r.consume("song",2)
        assertEquals(1,r.peek("song",2,setOf(0,1)))
    }
    @Test fun newsAlwaysNeutral() {
        assertEquals(FmPersonality.PROFESSIONAL,FmDeliveryDirector().select(listOf(FmIntervention.NEWS),"rock",14))
    }
    @Test fun knownSalsaVariesAfterActualStart() {
        val d=FmDeliveryDirector()
        val plan=listOf(FmIntervention.SONG)
        val a=d.select(plan,"salsa",12)
        assertEquals(FmPersonality.CHARISMATIC,a)
        assertEquals(a,d.select(plan,"salsa",12))
        d.consumed(a)
        assertEquals(FmPersonality.ORIGINAL,d.select(plan,"salsa",12))
    }
    @Test fun nighttimeGreetingIsCalm() {
        assertEquals(FmPersonality.RELAX,FmDeliveryDirector().select(listOf(FmIntervention.GREETING,FmIntervention.SONG),null,23))
    }
    @Test fun unknownGenreCanUseAllProfiles() {
        val d=FmDeliveryDirector()
        val seen=mutableSetOf<FmPersonality>()
        repeat(6) { val p=d.select(listOf(FmIntervention.SONG),null,12); seen+=p; d.consumed(p) }
        assertEquals(6,seen.size)
    }
}
