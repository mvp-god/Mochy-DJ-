package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmSpeechProgressTest {
    @Test fun startupCannotHoldDuckingForever() {
        val p = FmSpeechProgress(100L)
        assertFalse(p.observe(200L, 0, 0L, false))
        assertFalse(p.stalled(3099L))
        assertTrue(p.stalled(3100L))
    }

    @Test fun actualProgressRenewsDeadline() {
        val p = FmSpeechProgress(0L)
        assertFalse(p.observe(50L, 0, 0L, true))
        assertTrue(p.observe(100L, 0, 50L, true))
        assertTrue(p.observe(2500L, 0, 2400L, true))
        assertFalse(p.stalled(5499L))
        assertTrue(p.stalled(5500L))
    }

    @Test fun bufferingDoesNotRenewDeadline() {
        val p = FmSpeechProgress(0L)
        assertTrue(p.observe(100L, 0, 10L, true))
        assertFalse(p.observe(2900L, 0, 30L, false))
        assertTrue(p.stalled(3100L))
    }

    @Test fun nextClipMayResetPosition() {
        val p = FmSpeechProgress(0L)
        assertTrue(p.observe(100L, 0, 900L, true))
        assertTrue(p.observe(2500L, 1, 0L, true))
        assertFalse(p.stalled(5000L))
        assertTrue(p.observe(5100L, 1, 20L, true))
    }

    @Test fun unchangedPositionIsNotProgress() {
        val p = FmSpeechProgress(0L)
        assertTrue(p.observe(100L, 0, 20L, true))
        assertFalse(p.observe(1000L, 0, 20L, true))
        assertFalse(p.observe(2000L, 0, 20L, true))
        assertTrue(p.stalled(3100L))
    }
}
