package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class SignaturePresentationPolicyTest {
    @Test fun portraitRemovesOnlyFullyExpandedForegroundArt() {
        assertEquals(1f, SignaturePresentationPolicy.foregroundArtAlpha(true, false, 0f, 0f), .001f)
        assertEquals(0f, SignaturePresentationPolicy.foregroundArtAlpha(true, false, 1f, 0f), .001f)
        assertEquals(1f, SignaturePresentationPolicy.foregroundArtAlpha(false, false, 1f, 0f), .001f)
    }
    @Test fun lyricsAndStudioRetainArt() {
        assertEquals(1f, SignaturePresentationPolicy.foregroundArtAlpha(true, true, 1f, 0f), .001f)
        assertEquals(1f, SignaturePresentationPolicy.foregroundArtAlpha(true, false, 1f, 1f), .001f)
    }
    @Test fun mediaOnlyBackdropDoesNotAffectTransitionsOrOtherStyles() {
        assertTrue(SignaturePresentationPolicy.mediaOnlyBackdrop(true, false, 1f, 0f))
        assertFalse(SignaturePresentationPolicy.mediaOnlyBackdrop(true, false, .5f, 0f))
        assertFalse(SignaturePresentationPolicy.mediaOnlyBackdrop(true, true, 1f, 0f))
        assertFalse(SignaturePresentationPolicy.mediaOnlyBackdrop(true, false, 1f, .5f))
        assertFalse(SignaturePresentationPolicy.mediaOnlyBackdrop(false, false, 1f, 0f))
    }
    @Test fun openingPlayerNeverSamplesFrozenHome() {
        assertFalse(SignaturePresentationPolicy.usePlayerOverlay(0f))
        assertTrue(SignaturePresentationPolicy.usePlayerOverlay(.1f))
        assertTrue(SignaturePresentationPolicy.usePlayerOverlay(1f))
    }
    @Test fun waveClockStopsOutsideVisiblePlayingMotionBudget() {
        assertTrue(SignaturePresentationPolicy.flowClock(true, true, true, false))
        assertFalse(SignaturePresentationPolicy.flowClock(false, true, true, false))
        assertFalse(SignaturePresentationPolicy.flowClock(true, false, true, false))
        assertFalse(SignaturePresentationPolicy.flowClock(true, true, false, false))
        assertFalse(SignaturePresentationPolicy.flowClock(true, true, true, true))
    }
    @Test fun captureIsBoundedAndNeverRunsHiddenOrObscured() {
        assertTrue(SignaturePresentationPolicy.canCaptureMedia(true, true, false, 1L, Long.MIN_VALUE))
        assertFalse(SignaturePresentationPolicy.canCaptureMedia(true, true, false, 399L, 0L))
        assertTrue(SignaturePresentationPolicy.canCaptureMedia(true, true, false, 400L, 0L))
        assertFalse(SignaturePresentationPolicy.canCaptureMedia(true, true, true, 1000L, 0L))
        assertFalse(SignaturePresentationPolicy.canCaptureMedia(false, true, false, 1000L, 0L))
        assertFalse(SignaturePresentationPolicy.canCaptureMedia(true, false, false, 1000L, 0L))
    }
}
