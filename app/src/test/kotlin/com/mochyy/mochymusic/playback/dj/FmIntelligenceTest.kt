package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmIntelligenceTest {
    @Test fun greetingsFollowClock() {
        val fm = FmIntelligence()
        assertTrue(fm.greeting(2).startsWith("Buena madrugada"))
        assertTrue(fm.greeting(8).startsWith("Buenos días"))
        assertTrue(fm.greeting(14).startsWith("Buenas tardes"))
        assertTrue(fm.greeting(22).startsWith("Buenas noches"))
    }
    @Test fun greetingIsOptInAndConsumedOnce() {
        val fm = FmIntelligence()
        assertFalse(fm.greetingDue(false, 0))
        assertTrue(fm.greetingDue(true, 0))
        fm.consumeGreeting()
        assertFalse(fm.greetingDue(true, 1000))
        fm.resetGreeting()
        assertTrue(fm.greetingDue(true, 1000))
    }
    @Test fun failureIsBounded() {
        val fm = FmIntelligence()
        fm.failGreeting(0)
        assertFalse(fm.greetingDue(true, 4999))
        assertTrue(fm.greetingDue(true, 5000))
        fm.failGreeting(5000)
        fm.failGreeting(10000)
        assertFalse(fm.greetingDue(true, 30000))
    }
    @Test fun factsAdvanceOnlyAfterConsumption() {
        val fm = FmIntelligence()
        val seen = mutableSetOf<String>()
        var last = ""
        repeat(9) {
            val current = fm.fact()
            assertEquals(current, fm.fact())
            assertTrue(seen.add(current))
            fm.consumeFact()
            last = current
        }
        assertNotEquals(last, fm.fact())
    }
}
