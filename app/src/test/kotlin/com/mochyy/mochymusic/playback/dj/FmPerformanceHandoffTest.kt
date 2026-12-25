package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FmPerformanceHandoffTest {
    private val handoff = FmPerformanceHandoff()

    @Test fun overlapAllowsOnlyBoundedSilentPreparation() {
        handoff.begin("2:a", 8L, 10L)
        assertTrue(handoff.inWindow("2:a", 8L, 25_010L, true))
        assertFalse(handoff.inWindow("2:a", 8L, 25_011L, true))
        assertFalse(handoff.inWindow("2:a", 8L, 20_000L, false))
    }

    @Test fun lateReleaseStartsExactlyOneWindowIndependentOfSongPosition() {
        handoff.begin("2:a", 8L, 10L)
        handoff.release("2:a", 8L, 32_000L)
        handoff.release("2:a", 8L, 40_000L)
        assertFalse(handoff.inWindow("2:a", 8L, 31_999L, false))
        assertTrue(handoff.inWindow("2:a", 8L, 44_000L, false))
        assertFalse(handoff.inWindow("2:a", 8L, 44_001L, false))
    }

    @Test fun repeatedTrackAndSeekCannotInheritAnAnnouncement() {
        handoff.begin("2:a", 8L, 10L)
        handoff.release("2:a", 8L, 100L)
        assertFalse(handoff.inWindow("3:a", 8L, 101L, false))
        assertFalse(handoff.inWindow("2:a", 9L, 101L, false))
        handoff.begin("3:a", 9L, 102L)
        handoff.release("2:a", 8L, 103L)
        assertFalse(handoff.inWindow("3:a", 9L, 104L, false))
    }

    @Test fun cancellationOrMissingEntryNeverOpensAWindow() {
        handoff.begin(null, 8L, 10L)
        assertFalse(handoff.inWindow(null, 8L, 100L, true))
        handoff.begin("2:a", 8L, 10L)
        handoff.clear()
        handoff.release("2:a", 8L, 100L)
        assertFalse(handoff.inWindow("2:a", 8L, 101L, false))
    }
}
