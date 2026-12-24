package com.mochyy.mochymusic.ui.component

import org.junit.Assert.*
import org.junit.Test

class LyraGlowPolicyTest {
    @Test fun realVoiceControlsBrightnessWithoutSyntheticPhase() {
        val quiet = LyraGlowPolicy.glowAlpha(.05f)
        val medium = LyraGlowPolicy.glowAlpha(.2f)
        val loud = LyraGlowPolicy.glowAlpha(.5f)
        assertTrue(quiet > 0f)
        assertTrue(quiet < medium && medium < loud)
        assertTrue(loud < LyraGlowPolicy.glowAlpha(1f))
        assertEquals(1f, LyraGlowPolicy.glowAlpha(1f), .001f)
    }
    @Test fun silenceAndUnknownCannotIlluminateFlash() {
        for (level in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, 0f, -.5f))
            assertEquals(0f, LyraGlowPolicy.glowAlpha(level), .001f)
        assertEquals(0f, LyraGlowPolicy.glowAlpha(.01f), .001f)
        assertEquals(1f, LyraGlowPolicy.glowAlpha(2f), .001f)
    }
    @Test fun unavailablePcmCanExposeOnlyRealProgress() {
        assertEquals(.6f, LyraGlowPolicy.fallbackProgress(null, .6f)!!, .001f)
        assertNull(LyraGlowPolicy.fallbackProgress(null, Float.NaN))
        assertNull(LyraGlowPolicy.fallbackProgress(null, null))
        assertEquals(1f, LyraGlowPolicy.fallbackProgress(null, 1.5f)!!, .001f)
        assertEquals(0f, LyraGlowPolicy.glowAlpha(null), .001f)
    }
    @Test fun measuredSilenceIsNotMissingPcm() {
        assertEquals(0f, LyraGlowPolicy.level(0f)!!, .001f)
        assertNull(LyraGlowPolicy.level(null))
        assertNull(LyraGlowPolicy.fallbackProgress(0f, .8f))
        assertNull(LyraGlowPolicy.fallbackProgress(.4f, .8f))
    }
    @Test fun meterOnlyLivesWhenVisibleMotionAndBudgetAllow() {
        assertTrue(LyraGlowPolicy.mayObserve(true, true, false, true, 1f))
        assertFalse(LyraGlowPolicy.mayObserve(false, true, false, true, 1f))
        assertFalse(LyraGlowPolicy.mayObserve(true, false, false, true, 1f))
        assertFalse(LyraGlowPolicy.mayObserve(true, true, true, true, 1f))
        assertFalse(LyraGlowPolicy.mayObserve(true, true, false, false, 1f))
        assertFalse(LyraGlowPolicy.mayObserve(true, true, false, true, 0f))
        assertFalse(LyraGlowPolicy.mayObserve(true, true, false, true, Float.NaN))
    }
    @Test fun unknownBudgetDoesNotSuppressMeasuredSpeech() {
        assertFalse(LyraGlowPolicy.severeBudget(null))
        assertTrue(LyraGlowPolicy.severeBudget(0))
        for (searches in 1..4) assertFalse(LyraGlowPolicy.severeBudget(searches))
    }

    @Test fun originalSpeakingBarsAndCrystalShareActualSpeechWithoutSyntheticActivity() {
        for (sample in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -.2f, 0f, .01f)) {
            assertEquals(0f, LyraGlowPolicy.speechEnvelope(sample), .001f)
            assertEquals(0f, LyraGlowPolicy.glowAlpha(sample), .001f)
        }
        for (sample in listOf(.05f, .3f, .8f, 1f)) {
            assertEquals(sample, LyraGlowPolicy.speechEnvelope(sample), .001f)
            assertTrue(LyraGlowPolicy.glowAlpha(sample) > 0f)
            for (i in 0 until LyraBarPolicy.count) {
                val silent = LyraBarPolicy.height(LyraVisualState.Speaking, i, 0f)
                val measured = LyraBarPolicy.height(LyraVisualState.Speaking, i, LyraGlowPolicy.speechEnvelope(sample))
                assertTrue(measured > silent)
            }
        }
        assertEquals(1f, LyraGlowPolicy.speechEnvelope(2f), .001f)
    }
}
