package com.mochyy.mochymusic.ui.component

import org.junit.Assert.assertEquals
import org.junit.Test

class LyraHoldPolicyTest {
    @Test fun requiresThreeSeconds() {
        assertEquals(3000L, LyraHoldPolicy.DURATION_MS)
        assertEquals(1f, LyraHoldPolicy.progress(3000L), .0001f)
    }
    @Test fun halfwayMatchesThePhysicalHold() {
        assertEquals(.5f, LyraHoldPolicy.progress(1500L), .0001f)
    }
    @Test fun clampsProgressAtBothEnds() {
        assertEquals(0f, LyraHoldPolicy.progress(-1L), .0001f)
        assertEquals(1f, LyraHoldPolicy.progress(9000L), .0001f)
    }
}
