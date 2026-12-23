package com.mochyy.mochymusic.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreFlowMotionPolicyTest {
    @Test fun balancedDecorationDoesNotExceedThirtyTicksPerSecond() {
        val ms = QoreFlowMotionPolicy.intervalMs(true, true, false, false)
        assertEquals(34L, ms)
        assertTrue(1000.0 / ms <= 30.0)
    }

    @Test fun immersiveDecorationStillHasASixtyTickCap() {
        val ms = QoreFlowMotionPolicy.intervalMs(true, true, false, true)
        assertEquals(17L, ms)
        assertTrue(1000.0 / ms <= 60.0)
    }

    @Test fun hiddenOrPausedCannotScheduleDecorationEvenInImmersive() {
        assertEquals(0L, QoreFlowMotionPolicy.intervalMs(false, true, false, true))
    }

    @Test fun reducedMotionAlwaysStopsDecoration() {
        assertEquals(0L, QoreFlowMotionPolicy.intervalMs(true, false, false, true))
    }

    @Test fun economyWinsOverAnyHigherQualityHint() {
        assertEquals(0L, QoreFlowMotionPolicy.intervalMs(true, true, true, true))
        assertEquals(0L, QoreFlowMotionPolicy.intervalMs(true, true, true, false))
    }
}
