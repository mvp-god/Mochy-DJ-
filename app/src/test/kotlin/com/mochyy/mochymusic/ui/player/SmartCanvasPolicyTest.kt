package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class SmartCanvasPolicyTest {
    @Test fun fixedEightSecondsAndShortSource() {
        assertEquals(SmartCanvasPolicy.Clip(12_000,20_000), SmartCanvasPolicy.clip(20_000, 19_000))
        assertEquals(SmartCanvasPolicy.Clip(0,6_000), SmartCanvasPolicy.clip(6_000, 4_000))
        assertNull(SmartCanvasPolicy.clip(0, 0))
    }

    @Test fun exactIdentityAndDurationGuardManualSelection() {
        val saved = SmartCanvasPolicy.Choice("one",20_000,5_000)
        assertEquals(SmartCanvasPolicy.Clip(5_000,13_000), SmartCanvasPolicy.restore(saved,"one",20_000))
        assertNull(SmartCanvasPolicy.restore(saved,"different",20_000))
        assertNull(SmartCanvasPolicy.restore(saved,"one",21_000))
        assertNull(SmartCanvasPolicy.restore(null,"one",20_000))
    }

    @Test fun requiresContiguousBoundedCache() {
        assertFalse(SmartCanvasPolicy.completeCache(900, false))
        assertFalse(SmartCanvasPolicy.completeCache(-1, true))
        assertFalse(SmartCanvasPolicy.completeCache(SmartCanvasPolicy.MaxSourceBytes+1, true))
        assertTrue(SmartCanvasPolicy.completeCache(900, true))
    }

    @Test fun resolutionAndPressureGate() {
        assertTrue(SmartCanvasPolicy.qualityAllowed(720,1280,false))
        assertFalse(SmartCanvasPolicy.qualityAllowed(1080,1920,false))
        assertTrue(SmartCanvasPolicy.qualityAllowed(1920,1080,true))
        assertFalse(SmartCanvasPolicy.qualityAllowed(2160,3840,true))
    }

    private fun frames(light:Double=.5, contrast:Double=.18, movement:Double=.12) =
        (0..40).map { SmartCanvasPolicy.Frame(it*1_000L, light, contrast, movement) }

    @Test fun measuredMiddleSceneNotUnobservedOrBlackStaticCut() {
        val clip = SmartCanvasPolicy.automatic(40_000, frames())!!
        assertTrue(clip.startMs in 12_000L..28_000L)
        assertEquals(8_000L,clip.endMs-clip.startMs)
        assertNull(SmartCanvasPolicy.automatic(40_000, emptyList()))
        assertNull(SmartCanvasPolicy.automatic(40_000, frames(light=.01)))
        assertNull(SmartCanvasPolicy.automatic(40_000, frames(contrast=.01)))
        assertNull(SmartCanvasPolicy.automatic(40_000, frames(movement=.0)))
        assertNull(SmartCanvasPolicy.automatic(40_000, frames(movement=.8)))
        assertNull(SmartCanvasPolicy.automatic(40_000, frames().filterIndexed { i,_ -> i%3==0 }))
    }

    @Test fun evidenceComesFromActualPixelDifference() {
        val pixels = SmartCanvasPolicy.luminance(intArrayOf(0xff000000.toInt(),0xffffffff.toInt()))
        val frame = SmartCanvasPolicy.frame(0,pixels,pixels.reversedArray())
        assertEquals(.5, frame.light, .0001)
        assertEquals(.5, frame.contrast, .0001)
        assertEquals(1.0, frame.movement!!, .0001)
    }
}
