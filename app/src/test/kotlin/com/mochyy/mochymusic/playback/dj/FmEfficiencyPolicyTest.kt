package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmEfficiencyPolicyTest {
    @Test fun enabledPlaybackAndBufferingStayResponsive() {
        assertEquals(250L, FmEfficiencyPolicy.tickIntervalMs(true, true, false, false))
    }
    @Test fun pausedAndDisabledWorkUseIdleCadence() {
        assertEquals(1000L, FmEfficiencyPolicy.tickIntervalMs(true, false, false, false))
        assertEquals(1000L, FmEfficiencyPolicy.tickIntervalMs(false, true, false, false))
        assertEquals(1000L, FmEfficiencyPolicy.tickIntervalMs(false, false, false, false))
    }
    @Test fun activeSpeechAndOwnedPauseKeepFastCadence() {
        assertEquals(250L, FmEfficiencyPolicy.tickIntervalMs(false, false, true, false))
        assertEquals(250L, FmEfficiencyPolicy.tickIntervalMs(true, false, true, false))
    }
    @Test fun pendingVolumeRestorationOverridesIdle() {
        assertEquals(250L, FmEfficiencyPolicy.tickIntervalMs(false, false, false, true))
    }
    @Test fun stableContextIsThrottledButNotStarved() {
        assertFalse(FmEfficiencyPolicy.contextCheckDue(999L, 0L, true))
        assertTrue(FmEfficiencyPolicy.contextCheckDue(1000L, 0L, true))
        assertTrue(FmEfficiencyPolicy.contextCheckDue(1200L, 0L, true))
    }
    @Test fun changedCurrentOrNextTrackRefreshesImmediately() {
        assertTrue(FmEfficiencyPolicy.contextCheckDue(10L, 0L, false))
    }
    @Test fun clockAnomalyDoesNotFreezeContext() {
        assertTrue(FmEfficiencyPolicy.contextCheckDue(10L, 100L, true))
    }
    @Test fun idlePollingReducesNominalChecksAndStaysWithinTimerBound() {
        assertEquals(3600L, 3600000L / FmEfficiencyPolicy.IdleTickMs)
        assertEquals(14400L, 3600000L / FmEfficiencyPolicy.ActiveTickMs)
        assertTrue(FmEfficiencyPolicy.IdleTickMs <= 2000L)
    }
}
