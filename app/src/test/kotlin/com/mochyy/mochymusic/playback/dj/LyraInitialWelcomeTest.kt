package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class LyraInitialWelcomeTest {
    @Test fun firstOrdinarySelectionReservesAtZero() {
        assertTrue(LyraPreRoll.ordinaryWelcome(true, false, true, true, 0, true))
        assertFalse(LyraPreRoll.ordinaryWelcome(true, false, true, true, 17_000, true))
        assertFalse(LyraPreRoll.ordinaryWelcome(true, false, false, true, 0, true))
        assertFalse(LyraPreRoll.ordinaryWelcome(true, false, true, false, 0, true))
    }
    @Test fun genuineNewSessionButNotOrdinaryTrackChangeOrBriefResume() {
        assertTrue(LyraPreRoll.ordinaryWelcome(false, true, true, true, 0, true))
        assertFalse(LyraPreRoll.ordinaryWelcome(false, false, true, true, 0, true))
        assertFalse(LyraPreRoll.ordinaryWelcome(false, true, true, true, 0, false))
    }
    @Test fun peekDoesNotConsumeNewSessionBoundary() {
        val s = FmSmartScheduler()
        s.observePlayback(0, true, 10)
        s.observePlayback(1_000, false, 10)
        assertFalse(s.willStartNewSession(5_000, 10))
        assertTrue(s.willStartNewSession(902_000, 10))
        assertTrue(s.willStartNewSession(902_000, 10))
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION, s.observePlayback(902_000, true, 10))
        assertFalse(s.willStartNewSession(902_001, 10))
    }
    @Test fun genuineIdleDismissalGetsNewWelcomeWithoutWaitingFifteenMinutes() {
        val s = FmSmartScheduler()
        s.observePlayback(0, true, 10)
        s.taskRemovedWhileIdle(1_000)
        assertTrue(s.willStartNewSession(2_000, 10))
        assertEquals(FmSmartScheduler.PlaybackChange.NEW_SESSION, s.observePlayback(2_000, true, 10))
    }
    @Test fun welcomeWaitsForProviderEvenAfterNormalAnnouncementDeadline() {
        assertTrue(FmLyraReliability.songWindow(0, opening = true, transitionPreparing = false))
        assertEquals(5_000L, FmLyraReliability.MaximumAudibleTitleDelayMs)
        assertEquals(0L, FmLyraReliability.GreetingExtensionMs)
        assertTrue(LyraPreRoll.mayResume(true, true, true, true, true))
        assertFalse(LyraPreRoll.mayResume(true, false, true, true, true))
    }
}
