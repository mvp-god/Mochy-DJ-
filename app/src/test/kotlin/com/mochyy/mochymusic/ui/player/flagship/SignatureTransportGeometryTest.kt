package com.mochyy.mochymusic.ui.player.flagship

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class SignatureTransportGeometryTest {
    @Test fun normalPortraitRetainsLargeHitTargets() {
        val sizes = SignatureTransportGeometry.sizes(320f)
        assertEquals(52f, sizes.outer, 0.01f)
        assertEquals(68f, sizes.play, 0.01f)
    }

    @Test fun minimumWidthKeepsFiveAccessibleTargets() {
        val sizes = SignatureTransportGeometry.sizes(240f)
        assertEquals(48f, sizes.outer, 0.01f)
        assertEquals(48f, sizes.play, 0.01f)
    }

    @Test fun narrowWindowNeverOverflowsEvenAtFractionalDensities() {
        for (width in 1..320) {
            val sizes = SignatureTransportGeometry.sizes(width.toFloat())
            for (density in listOf(1f, 1.3f, 2.625f, 3.5f)) {
                val available = floor(width * density).toInt()
                val outer = floor(sizes.outer * density).toInt()
                val play = floor(sizes.play * density).toInt()
                val cells = listOf(outer, outer, play, outer, outer)
                val left = SignatureTransportGeometry.positions(available, cells, floor(6 * density).toInt())
                assertTrue(left.first() >= 0)
                for (i in 0..3) assertTrue(left[i] + cells[i] <= left[i + 1])
                assertTrue(left.last() + cells.last() <= available)
            }
        }
    }

    @Test fun normalWidthCentersCompactControlsWithSixDpGaps() {
        val left = SignatureTransportGeometry.positions(320, listOf(52, 52, 68, 52, 52), 6)
        assertEquals(listOf(10, 68, 126, 200, 258), left)
    }

    @Test fun tightWidthUsesMeasuredBoundsAndNoGaps() {
        val left = SignatureTransportGeometry.positions(240, List(5) { 48 }, 6)
        assertEquals(listOf(0, 48, 96, 144, 192), left)
    }

    @Test fun verticalLiftKeepsMinimumGapAndLeavesTinyScreensAlone() {
        assertEquals(18f, SignatureTransportGeometry.lift(32f, 40f), 0f)
        assertEquals(3f, SignatureTransportGeometry.lift(3f, 20f), 0f)
        assertEquals(2f, SignatureTransportGeometry.lift(8f, 14f), 0f)
        assertEquals(0f, SignatureTransportGeometry.lift(8f, 8f), 0f)
    }
}
