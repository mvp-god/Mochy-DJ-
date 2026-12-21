package com.mochyy.mochymusic.ui.theme

import org.junit.Assert.*
import org.junit.Test

class QoreAdaptiveDisplayTest {
    private val rates = floatArrayOf(30f, 60f, 90f, 120f)
    private fun select(mode: QoreDisplayMode = QoreDisplayMode.AUTO, foreground: Boolean = true,
                       touch: Boolean = false, player: Boolean = false, heat: Int = 0,
                       saver: Boolean = false, economy: Boolean = false, arr: Boolean = true,
                       choices: FloatArray = rates): Float =
        QoreDisplayPolicy.request(mode, foreground, touch, player, heat, saver, economy, arr, choices)

    @Test fun legacyMigrationPreservesPreferenceAndExplicitSelection() {
        assertEquals(QoreDisplayMode.AUTO, QoreDisplayPolicy.mode("legacy", true))
        assertEquals(QoreDisplayMode.BALANCED, QoreDisplayPolicy.mode("legacy", false))
        assertEquals(QoreDisplayMode.AUTO, QoreDisplayPolicy.mode("auto", false))
    }
    @Test fun activeGesturesUseHighestRateAndIdleReleasesIt() {
        assertEquals(120f, select(touch = true), 0f)
        assertEquals(30f, select(), 0f)
        assertEquals(60f, select(player = true), 0f)
        assertEquals(60f, select(arr = false), 0f)
    }
    @Test fun balancedAndEconomyRespectMotionAndContent() {
        assertEquals(60f, select(mode = QoreDisplayMode.BALANCED, touch = true), 0f)
        assertEquals(30f, select(mode = QoreDisplayMode.ECONOMY), 0f)
        assertEquals(60f, select(mode = QoreDisplayMode.ECONOMY, player = true), 0f)
    }
    @Test fun explicitMaximumAndSystemAreHonoredOnlyWhenCool() {
        assertEquals(120f, select(QoreDisplayMode.MAX), 0f)
        assertEquals(0f, select(QoreDisplayMode.SYSTEM), 0f)
        assertEquals(60f, select(QoreDisplayMode.MAX, touch = true, heat = 1), 0f)
        assertEquals(30f, select(QoreDisplayMode.SYSTEM, heat = 3), 0f)
    }
    @Test fun saverAndVisualEconomyOverrideMaximum() {
        assertEquals(60f, select(QoreDisplayMode.MAX, touch = true, saver = true), 0f)
        assertEquals(30f, select(QoreDisplayMode.MAX, economy = true), 0f)
    }
    @Test fun hiddenWindowMakesNoRequest() {
        assertEquals(0f, select(QoreDisplayMode.MAX, foreground = false, touch = true), 0f)
    }
    @Test fun unsupportedOrInvalidRatesNeverInventHardwareModes() {
        assertEquals(0f, select(choices = floatArrayOf(Float.NaN, -1f, 0f)), 0f)
        assertEquals(90f, select(touch = true, choices = floatArrayOf(60f, 90f)), 0f)
        assertEquals(48f, select(choices = floatArrayOf(48f), arr = false), 0f)
    }
    @Test fun gestureLeaseExpiresAndDoesNotSurviveClockReset() {
        assertEquals(1200L, QoreDisplayPolicy.remainingInteraction(100L, 100L))
        assertEquals(200L, QoreDisplayPolicy.remainingInteraction(1100L, 100L))
        assertEquals(0L, QoreDisplayPolicy.remainingInteraction(1300L, 100L))
        assertEquals(0L, QoreDisplayPolicy.remainingInteraction(1L, 100L))
        assertEquals(0L, QoreDisplayPolicy.remainingInteraction(100L, -1L))
    }
}
