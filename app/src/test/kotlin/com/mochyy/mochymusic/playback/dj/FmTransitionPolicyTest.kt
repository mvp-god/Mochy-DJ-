package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmTransitionPolicyTest {
    @Test fun armedTransitionStillBlocksVoice() {
        assertTrue(FmTransitionPolicy.blocks(true, false))
    }
    @Test fun overlappingDecksStillBlockVoice() {
        assertTrue(FmTransitionPolicy.blocks(false, true))
        assertTrue(FmTransitionPolicy.blocks(true, true))
    }
    @Test fun tempoRecoveryAloneDoesNotBlockVoice() {
        assertFalse(FmTransitionPolicy.blocks(false, false))
    }
    @Test fun incomingTrackCanPrepareSilentlyDuringOverlap() {
        assertTrue(FmTransitionPolicy.canPrepare(true, "1:next", "1:next"))
    }
    @Test fun staleOrUnidentifiedTrackCannotPrepareInOverlap() {
        assertFalse(FmTransitionPolicy.canPrepare(true, "1:next", "2:other"))
        assertFalse(FmTransitionPolicy.canPrepare(true, null, null))
        assertFalse(FmTransitionPolicy.canPrepare(false, "1:next", "1:next"))
    }
    @Test fun onlyStrictIntroCutsSpeechAtLyricBoundary() {
        assertTrue(FmTransitionPolicy.stopsAtIntroEnd("intro"))
        assertFalse(FmTransitionPolicy.stopsAtIntroEnd("adaptive"))
        assertFalse(FmTransitionPolicy.stopsAtIntroEnd("overlay"))
        assertFalse(FmTransitionPolicy.stopsAtIntroEnd("pause"))
    }
}
