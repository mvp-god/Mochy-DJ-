package com.mochyy.mochymusic.ui.component

import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.DjSessionPhase
import com.mochyy.mochymusic.crossmix.MergeFxFamily
import org.junit.Assert.*
import org.junit.Test

class DjQoreMonitorTest {
    private val planned = DjQorePair("next-secret-track", 7, 52, CrossmixStyle.BassSwap, MergeFxFamily.FILTER_BASS_SWAP, targetPeak = 1.1f)
    private val heard = DjQorePair("last-secret-track", 7, 51, CrossmixStyle.EchoOut, MergeFxFamily.ECHO_RELEASE, acceptedPeak = 1.06f, dropRms = 0.04f)
    private val active = planned.copy(dropName = "actual-drop", beatRms = 0.08f)
    private val snapshot = DjQoreMonitorSnapshot(
        phase = DjSessionPhase.PREPARE, planned = planned, active = active, last = heard, sessionId = 7, epoch = 52,
    )

    @Test fun prepareNeverPresentsAnActiveTransition() {
        assertEquals("Preparando", snapshot.phaseLabel(true))
        assertEquals(planned, snapshot.displayedPlan())
        assertNull(snapshot.displayedActive())
        assertEquals(heard, snapshot.displayedLast())
    }

    @Test fun activeTransitionNeverPresentsPlanAsActive() {
        val mixing = snapshot.copy(phase = DjSessionPhase.RELEASE)
        assertEquals("Mixing", mixing.phaseLabel(false))
        assertNull(mixing.displayedPlan())
        assertEquals(active, mixing.displayedActive())
        assertEquals(heard, mixing.displayedLast())
        assertNull(mixing.copy(active = null).displayedActive())
    }

    @Test fun pairScopePreventsCrossEpochAndSessionLeakage() {
        assertNull(snapshot.copy(epoch = 53).displayedPlan())
        assertNull(snapshot.copy(sessionId = 8).displayedLast())
        assertNull(snapshot.copy(epoch = 50).displayedLast())
        assertNull(snapshot.copy(phase = DjSessionPhase.DROP, epoch = 53).displayedActive())
    }

    @Test fun blockedAndOffStatesAreNotPresentedAsMixing() {
        assertEquals("En espera", snapshot.copy(blockedReason = "blocked").phaseLabel(true))
        val off = snapshot.copy(phase = DjSessionPhase.OFF)
        assertEquals("Off", off.phaseLabel(false))
        assertNull(off.displayedPlan())
        assertNull(off.displayedActive())
        assertNull(off.displayedLast())
    }

    @Test fun audibleBpmRequiresActualMeasuredSpeed() {
        assertEquals(132f, audibleBpm(120f, 1.1f)!!, 0.001f)
        assertNull(audibleBpm(120f, null))
        assertNull(audibleBpm(null, 1.1f))
        assertNull(audibleBpm(120f, Float.NaN))
        assertNull(audibleBpm(-120f, 1.1f))
    }

    @Test fun unknownMeasurementsRemainUnavailableNotInvented() {
        assertEquals("—", bpmText(Float.NaN))
        assertEquals("—", speedText(null))
        assertEquals("—", confidenceText(-0.2f))
        assertEquals("—", levelText(null))
        assertEquals("0.0000", levelText(0f)) // measured silence differs from absent measurement
        assertEquals("85%", confidenceText(.85f))
    }

    @Test fun privateReportDoesNotLeakMediaOrRawContext() {
        val report = snapshot.copy(
            nextTitle = "Private artist and track",
            blockedReason = "private/path",
            analysisReason = "private-key",
            planned = planned.copy(fallbackReason = "private-url"),
            last = heard.copy(instruments = "private-instrument-description"),
        ).privateReport()
        assertTrue(report.contains("planned: Bass swap"))
        assertTrue(report.contains("last: Echo out"))
        assertTrue(report.contains("target=1.10×; accepted=—"))
        assertTrue(report.contains("target=—; accepted=1.06×"))
        assertFalse(report.contains("secret-track"))
        assertFalse(report.contains("Private artist"))
        assertFalse(report.contains("private"))
        assertFalse(report.contains("null"))
        assertFalse(report.contains("FILTER_BASS_SWAP"))
        assertFalse(report.contains("active:"))
    }

    @Test fun localizedFallbackLabelsAreHumanReadable() {
        assertEquals("No reliable beat grid for the current track", reasonText("outgoing_grid_unavailable", false))
        assertEquals("Falta una cuadrícula rítmica fiable en la próxima pista", reasonText("incoming_grid_unavailable", true))
        assertEquals("Unknown state", reasonText("unknown_state", false))
    }
}
