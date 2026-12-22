package com.mochyy.mochymusic.ui.player.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QoreVisualDiagnosticsAndBugReportTest {

    @Test
    fun diagnosticsTrackSmartCanvasFieldsWithoutExposingPrivateIdentifiers() {
        VisualPlaybackDiagnostics.updateSmartCanvasState(
            mode = "LOOP_15",
            requestedDurationMs = 15_000L,
            effectiveDurationMs = 15_000L,
        )
        VisualPlaybackDiagnostics.updateQualityAndRuntime(
            effectiveQualityLines = 480,
            activeVisualSessions = 1,
            surfaceAttached = true,
            animationTier = "REDUCED",
            thermalStatus = 2,
            powerSaver = false,
        )
        VisualPlaybackDiagnostics.recordVisualError(errorCode = 4001, fallbackReason = "DECODER_EXHAUSTED")
        VisualPlaybackDiagnostics.updateCacheBytes(12_582_912L)

        val snap = VisualPlaybackDiagnostics.snapshot()
        assertEquals("LOOP_15", snap.smartCanvasMode)
        assertEquals(15_000L, snap.requestedDurationMs)
        assertEquals(15_000L, snap.effectiveDurationMs)
        assertEquals(480, snap.effectiveQualityLines)
        assertEquals(1, snap.activeVisualSessions)
        assertEquals(4001, snap.lastErrorCode)
        assertEquals("DECODER_EXHAUSTED", snap.fallbackReason)
        assertEquals(12_582_912L, snap.visualCacheBytes)

        val summary = snap.toString()
        assertFalse(summary.contains("http://"))
        assertFalse(summary.contains("https://"))
        assertFalse(summary.contains("googlevideo"))
    }
}
