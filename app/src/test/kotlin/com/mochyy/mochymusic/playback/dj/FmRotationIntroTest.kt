package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
class FmRotationIntroTest {
    @Test fun noReplacementAcross200() {
        val c = PhraseCycle((0 until 200).map { "Frase $it" }) { 0 }
        var used = emptySet<Int>()
        var last = -1
        repeat(200) { val result = c.next(used,last); assertFalse(result.first in used); last=result.first; used=result.second }
        assertEquals(200,used.size)
        assertNotEquals(last,c.next(used,last).first)
    }
    @Test fun noConsumeBeforePlayback() {
        val r = FmPhraseRotation(draw={0})
        assertEquals(r.peek("hour",8),r.peek("hour",8))
        r.consume("hour",8)
        assertEquals(1,r.peek("hour",8))
    }
    @Test fun persistedRotationAcrossRestart() {
        val storage = mutableMapOf<String,String>()
        fun new() = FmPhraseRotation({ storage[it] },{ k,v -> storage[k]=v },{0})
        val a = new(); assertEquals(0,a.peek("hour",8)); a.consume("hour",8)
        assertEquals(1,new().peek("hour",8))
    }
    @Test fun independentBagsAndBoundary() {
        val r = FmPhraseRotation(draw={it-1})
        val seen = mutableSetOf<Int>()
        var last = -1
        repeat(5) { last=r.peek("weather",5); assertTrue(seen.add(last)); r.consume("weather",5) }
        assertNotEquals(last,r.peek("weather",5))
        assertEquals(4,r.peek("news",5))
    }
    @Test fun factualBulletinsPreserveOriginal() {
        for (k in BulletinKind.values()) for (i in 0 until FmVariedPhrases.BulletinCount)
            assertTrue(FmVariedPhrases.bulletin(k,i,"Según fuente: dato.").contains("Según fuente: dato."))
    }
    @Test fun lyricWindowRequiresReliableTiming() {
        assertNull(SmartIntroWindow.end(listOf(0,12000,18000),0,0))
        assertNull(SmartIntroWindow.end(listOf(12000,18000),0,0))
        assertEquals(11000L,SmartIntroWindow.end(listOf(12000,18000,24000),500,-500)!!)
    }
    @Test fun windowFitsWithMarginAndSpeed() {
        assertTrue(SmartIntroWindow.fits(12000,1000,4000,1f,1000))
        assertFalse(SmartIntroWindow.fits(12000,1000,4000,2f,1000))
        assertFalse(SmartIntroWindow.fits(12000,9000,4000,1f))
    }
    @Test fun stopBeforeEstimatedVocal() {
        assertFalse(SmartIntroWindow.stop(12000,9999))
        assertTrue(SmartIntroWindow.stop(12000,10000))
        assertFalse(SmartIntroWindow.fits(12000,0,-1,1f))
    }
}
