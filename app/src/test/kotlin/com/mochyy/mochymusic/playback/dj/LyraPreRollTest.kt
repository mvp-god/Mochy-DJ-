package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraPreRollTest {
    @Test fun freshRequestMayReserveTheFirstSample() {
        for (mode in listOf("adaptive", "pause")) {
            assertTrue(LyraPreRoll.allowed(true, true, 0L, mode, true))
        }
    }

    @Test fun normalSearchAndPausedRequestsKeepTheirUsualBehavior() {
        assertFalse(LyraPreRoll.allowed(false, true, 0L, "adaptive", true))
        assertFalse(LyraPreRoll.allowed(true, false, 0L, "adaptive", true))
    }

    @Test fun noRestartAfterASeekOrUnresolvedPosition() {
        for (position in listOf(-1L, 1L, 20_000L)) {
            assertFalse(LyraPreRoll.allowed(true, true, position, "adaptive", true))
        }
    }

    @Test fun strictOverlayAndBlockedRoutesNeverForceAPause() {
        for (mode in listOf("intro", "overlay", "unknown")) {
            assertFalse(LyraPreRoll.allowed(true, true, 0L, mode, true))
        }
        assertFalse(LyraPreRoll.allowed(true, true, 0L, "pause", false))
    }

    @Test fun micMayOnlyRestoreAnOwnedPause() {
        assertTrue(LyraPreRoll.mayResume(true, true, true, true, true))
        assertFalse(LyraPreRoll.mayResume(false, true, true, true, true))
        assertFalse(LyraPreRoll.mayResume(true, true, true, false, true))
    }

    @Test fun changedSongUnplugOrUnsafeOutputInvalidateMicResume() {
        assertFalse(LyraPreRoll.mayResume(true, false, true, true, true))
        assertFalse(LyraPreRoll.mayResume(true, true, false, true, true))
        assertFalse(LyraPreRoll.mayResume(true, true, true, true, false))
    }
}
