package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class SignaturePlayerPolicyTest {
    @Test fun automaticPrefersVideoThenCanvas() {
        assertTrue(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.AUTO, true, false))
        assertFalse(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.AUTO, true, true))
        assertTrue(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.AUTO, true, false))
    }
    @Test fun coverNeverRequestsAutomaticVideoOrCanvas() {
        assertFalse(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.COVER, true, false))
        assertFalse(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.COVER, true, false))
    }
    @Test fun explicitCanvasNeverRequestsVideo() {
        assertFalse(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.CANVAS, true, false))
        assertTrue(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.CANVAS, true, false))
    }
    @Test fun explicitVideoFallsBackToArtwork() {
        assertTrue(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.VIDEO, true, false))
        assertFalse(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.VIDEO, true, false))
    }
    @Test fun economyDataSaverAndMotionDisabledSuppressAutomaticLiveMedia() {
        assertFalse(SignaturePlayerPolicy.liveAllowed(true, false, true))
        assertFalse(SignaturePlayerPolicy.liveAllowed(false, true, true))
        assertFalse(SignaturePlayerPolicy.liveAllowed(false, false, false))
        assertTrue(SignaturePlayerPolicy.liveAllowed(false, false, true))
    }
    @Test fun explicitVideoCanStillBeRequestedByExistingPlayerAction() {
        assertTrue(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.COVER, false, true))
    }
    @Test fun shadeStopsAreFiniteAndLegibleAtExtremes() {
        for (shade in listOf(-1f, 0f, .32f, 1f, 2f, Float.NaN)) {
            val stops = SignaturePlayerPolicy.shadeStops(shade)
            assertEquals(4, stops.size)
            assertTrue(stops.all { it in 0f..1f })
            assertTrue(stops.zipWithNext().all { it.first < it.second })
            assertTrue(stops.last() >= .78f)
        }
    }
    @Test fun invalidSavedModeReturnsAutomatic() {
        assertEquals(SignatureBackdropMode.AUTO, SignatureBackdropMode.stored("invalid"))
        assertEquals(SignatureBackdropMode.COVER, SignatureBackdropMode.stored("COVER"))
    }
    @Test fun terminalNeverRequestsVideoOrCanvasButIsItsOwnMode() {
        assertFalse(SignaturePlayerPolicy.videoAllowed(SignatureBackdropMode.TERMINAL, true, false))
        assertFalse(SignaturePlayerPolicy.canvasAllowed(SignatureBackdropMode.TERMINAL, true, false))
        assertTrue(SignaturePlayerPolicy.terminalAllowed(SignatureBackdropMode.TERMINAL))
        assertFalse(SignaturePlayerPolicy.terminalAllowed(SignatureBackdropMode.AUTO))
        assertEquals(SignatureBackdropMode.TERMINAL, SignatureBackdropMode.stored("TERMINAL"))
    }
    @Test fun terminalTextUsesOnlyRealFactsAndIsBounded() {
        val lines = QoreTerminalText.lines("Song\nName", "Artist", "", true, false)
        assertTrue(lines.none { it.contains('\n') })
        assertTrue(lines.contains("source : local file"))
        assertTrue(lines.contains("state  : paused"))
        assertTrue(lines.none { it.startsWith("album") })
        assertEquals("-", QoreTerminalText.clean("   "))
        assertEquals(80, QoreTerminalText.clean("x".repeat(500)).length)
    }
}
