package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

/** Service-side session/retry rules, independent of the Android player and network. */
class FmListeningRecoveryTest {
    @Test fun bufferingAndOwnedIntroPauseKeepTheSession() {
        assertTrue(FmSmartScheduler.listening(true, true, true, false, false, false))
        assertTrue(FmSmartScheduler.listening(true, false, true, false, true, false))
        assertTrue(FmSmartScheduler.listening(true, false, true, false, false, true))
        assertTrue(FmSmartScheduler.listening(true, true, true, true, false, false))
    }

    @Test fun stalePlayIntentAfterEndOrStopIsNotListening() {
        assertFalse(FmSmartScheduler.listening(true, true, false, false, false, false))
        assertFalse(FmSmartScheduler.listening(true, false, true, false, false, false))
        assertFalse(FmSmartScheduler.listening(false, true, true, false, false, false))
    }

    @Test fun aRemovedIdleTaskArmsExactlyOneNewSession() {
        val s = FmSmartScheduler()
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(0, true))
        s.observePlayback(1_000, false)
        s.taskRemovedWhileIdle(1_100)
        s.reset(preserveIdle = true) // Locutor may be disabled meanwhile.
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION, s.observePlayback(2_000, true))
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(2_001, true))
    }

    @Test fun backgroundPlaybackDoesNotInventANewSession() {
        val s = FmSmartScheduler()
        s.observePlayback(0, true)
        // UI went away and returned; service playback never stopped.
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(30 * 60_000L, true))
    }

    @Test fun transientBreakDoesNotReplenishRetryButRealResumeDoesOnce() {
        val s = FmSmartScheduler()
        s.observePlayback(0, true)
        s.observePlayback(100, false)
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(1_000, true))
        s.observePlayback(2_000, false)
        assertEquals(FmSmartScheduler.PlaybackChange.RESUMED, s.observePlayback(4_000, true))
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(4_001, true))
    }

    @Test fun endedStateCanReachTheNormalIdleSessionBoundary() {
        val s = FmSmartScheduler()
        s.observePlayback(0, true)
        val ended = FmSmartScheduler.listening(true, true, false, false, false, false)
        s.observePlayback(1_000, ended)
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION, s.observePlayback(901_000, true))
    }

    @Test fun exhaustedUnheardSongGetsOnlyOneExtraAttemptWithoutShorteningBackoff() {
        val gate = DjAnnouncementGate()
        gate.observe("entry")
        gate.failed(0)
        gate.failed(3_000)
        gate.failed(9_000)
        assertTrue(gate.exhausted())
        gate.interrupted(9_100)
        assertTrue(gate.rearmUnheardOnResume())
        assertFalse(gate.canStart(17_999, 0))
        assertTrue(gate.canStart(18_000, 0))
        gate.failed(18_000)
        assertTrue(gate.exhausted())
        assertFalse(gate.rearmUnheardOnResume())
        assertFalse(gate.canStart(60_000, 0))
    }

    @Test fun heardSongIsNotRearmedOnBriefResumeButNewEntryIsEligible() {
        val gate = DjAnnouncementGate()
        gate.observe("entry")
        gate.started(0)
        gate.interrupted(2_000)
        assertFalse(gate.rearmUnheardOnResume())
        assertFalse(gate.canStart(20_000, 0))
        gate.observe("next")
        assertTrue(gate.canStart(20_000, 0))
    }

    @Test fun greetingRecoveryIsBoundedAndPreservesProviderBackoff() {
        val fm = FmIntelligence()
        fm.failGreeting(0)
        fm.failGreeting(5_000)
        fm.failGreeting(10_000)
        fm.interruptGreeting(10_100)
        assertTrue(fm.greetingExhausted())
        assertTrue(fm.rearmUnheardOnResume())
        assertFalse(fm.greetingDue(true, 14_999))
        assertTrue(fm.greetingDue(true, 15_000))
        fm.failGreeting(15_000)
        assertFalse(fm.rearmUnheardOnResume())
        assertTrue(fm.greetingExhausted())
        assertFalse(fm.greetingDue(true, 60_000))
    }

    @Test fun heardGreetingRemainsConsumedUntilARealNewSessionAndStillOptIn() {
        val fm = FmIntelligence()
        assertTrue(fm.greetingDue(true, 0))
        fm.consumeGreeting()
        fm.interruptGreeting(100)
        assertTrue(fm.wasGreeted())
        assertFalse(fm.rearmUnheardOnResume())
        assertFalse(fm.greetingDue(true, 90_000))
        fm.resetGreeting()
        assertFalse(fm.greetingDue(false, 90_000))
        assertTrue(fm.greetingDue(true, 90_000))
    }

    @Test fun dismissingOwnedPauseDoesNotBypassIntentDeckOrRouteGuards() {
        assertTrue(FmAdaptivePolicy.canResume(true, true, true, true, true, false))
        assertFalse(FmAdaptivePolicy.canResume(false, true, true, true, true, false))
        assertFalse(FmAdaptivePolicy.canResume(true, true, false, true, true, false))
        assertFalse(FmAdaptivePolicy.canResume(true, true, true, false, true, false))
        assertFalse(FmAdaptivePolicy.canResume(true, true, true, true, false, false))
        assertFalse(FmAdaptivePolicy.canResume(true, true, true, true, true, true))
    }
    @Test fun localDayChangeAfterPauseStartsFreshWithoutContinuousMidnightGreeting() {
        val s = FmSmartScheduler()
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(0, true, 2026358))
        s.observePlayback(1_000, false, 2026358)
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION, s.observePlayback(3_000, true, 2026359))
        assertEquals(FmSmartScheduler.PlaybackChange.NONE, s.observePlayback(4_000, true, 2026360))
    }
}
