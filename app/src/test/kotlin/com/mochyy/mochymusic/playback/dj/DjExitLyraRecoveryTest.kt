package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DjExitLyraRecoveryTest {
    @Test fun unheardAnnouncementGetsFreshBudgetAfterDj() {
        val g = DjAnnouncementGate()
        g.observe("a")
        repeat(3) { g.failed(1000L) }
        assertTrue(g.exhausted())
        g.restoreAfterDj()
        assertFalse(g.exhausted())
        assertTrue(g.canStart(0L, 0L))
    }
    @Test fun audibleAnnouncementIsNeverRepeatedAfterDj() {
        val g = DjAnnouncementGate()
        g.observe("a")
        g.completed(1000L)
        g.restoreAfterDj()
        assertTrue(g.wasAnnounced())
        assertFalse(g.canStart(100_000L, 0L))
    }
    @Test fun unheardGreetingRecoversButHeardGreetingStaysConsumed() {
        val i = FmIntelligence()
        repeat(3) { i.failGreeting(1000L) }
        assertTrue(i.greetingExhausted())
        i.restoreAfterDj()
        assertTrue(i.greetingDue(true, Long.MAX_VALUE))
        i.consumeGreeting()
        i.restoreAfterDj()
        assertFalse(i.greetingDue(true, Long.MAX_VALUE))
    }
}
