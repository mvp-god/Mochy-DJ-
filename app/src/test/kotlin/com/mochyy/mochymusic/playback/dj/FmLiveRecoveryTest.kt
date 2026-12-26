package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmLiveRecoveryTest {
    private val queue = LyraReplyQueue()
    private val session = FmVoiceSession(queue)
    private val scheduler = FmSmartScheduler()
    private var generation = 0L
    private fun live(active: Boolean) = session.setLive(active) { generation++ }

    @Test fun pausedReplyAndScheduledRetryCannotResurfaceAfterExit() {
        assertTrue(session.offer("respuesta", 0L))
        queue.fail(queue.next(1L)!!, 2L, 5000L, true)
        live(true)
        assertFalse(session.offer("Reanudamos", 100L))
        live(false)
        assertNull(queue.next(6000L))
        assertTrue(session.offer("nueva", 6001L))
        assertEquals("nueva", queue.next(6002L)?.text)
    }

    @Test fun modeChangeRevokesPendingOpeningEvenWhenItReturnsToNormalBeforeFish() {
        val opening = scheduler.select(0L, setOf(FmIntervention.GREETING, FmIntervention.SONG), false)
        assertEquals(2, opening.size)
        val pending = FmSpeechPlan("A", generation, 3L, 0L, opening)
        live(true)
        assertFalse(session.permits(pending.kinds, true, true, false))
        live(false)
        assertFalse(pending.valid("A", generation, 3L, 9000L))
        assertTrue(session.permits(opening, true, true, false))
    }

    @Test fun simultaneousSongAndHourWaitForTailAndRequireBothSwitchesAtOnset() {
        live(true)
        val ready = FmClockOnlyPolicy.filterReady(FmIntervention.entries.toSet(), session.profile, true)
        assertTrue(scheduler.select(0L, ready, true, urgentClock = true).isEmpty())
        val plan = scheduler.select(3000L, ready, false, urgentClock = true)
        assertEquals(listOf(FmIntervention.HOUR), plan)
        // P06-A02: In DJ QORE Clock Only, scheduled HOUR is permitted even while live FX are active.
        assertTrue(session.permits(plan, true, true, true))
        assertTrue(session.permits(plan, true, true, false))
        assertFalse(session.permits(plan, false, true, false))
        assertFalse(session.permits(plan, true, false, false))
        assertFalse(session.permits(plan + FmIntervention.SONG, true, true, false))
    }

    @Test fun repeatedServiceNotificationsDoNotInterruptPendingClock() {
        live(true)
        val clock = FmSpeechPlan("B", generation, 2L, 0L, listOf(FmIntervention.HOUR))
        live(true)
        assertTrue(clock.valid("B", generation, 2L, 300L))
        live(false)
        assertFalse(clock.valid("B", generation, 2L, 400L))
    }

    @Test fun slowNormalPresentationRemainsBoundToPromotedEntryAndRelease() {
        val handoff = FmPerformanceHandoff()
        handoff.begin("B", 42L, 0L)
        assertFalse(handoff.inWindow("B", 42L, 4000L, false))
        handoff.release("B", 42L, 7000L)
        val plan = scheduler.select(7000L, setOf(FmIntervention.SONG), false)
        assertTrue(session.permits(plan, true, false, false))
        assertTrue(handoff.inWindow("B", 42L, 18500L, false))
        assertFalse(handoff.inWindow("A", 42L, 18500L, false))
        assertFalse(handoff.inWindow("B", 43L, 18500L, false))
        assertFalse(handoff.inWindow("B", 42L, 19001L, false))
    }
}
