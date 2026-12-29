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

    @Test fun durations8_15_30On240sStayFullyInsideMiddle30To70Percent() {
        val d = 240_000L
        val denseFrames = (0..240).map { SmartCanvasPolicy.Frame(it * 1_000L, .5, .18, .12) }
        for (opt in SmartCanvasPolicy.DurationOption.entries) {
            val clip = SmartCanvasPolicy.automatic(d, denseFrames, opt.ms)
            assertNotNull("Expected valid clip for ${opt.seconds}s on 240s", clip)
            assertEquals(opt.ms, clip!!.lengthMs)
            assertTrue("Start ${clip.startMs} >= 30%", clip.startMs >= (d * .30).toLong())
            assertTrue("End ${clip.endMs} <= 70%", clip.endMs <= (d * .70).toLong())
        }
    }

    @Test fun shortMiddleWindowCentersAndVeryShortSourceUsesRealDuration() {
        // D=40s, L=30s -> middle 40% is only 16s (<30s), so centers within 0..10s
        val frames40 = (0..40).map { SmartCanvasPolicy.Frame(it * 1_000L, .5, .18, .12) }
        val centered = SmartCanvasPolicy.automatic(40_000L, frames40, 30_000L)
        assertNotNull(centered)
        assertEquals(30_000L, centered!!.lengthMs)
        assertTrue(centered.startMs in 0L..10_000L)

        // D=8s, L=30s -> real available 8s, never fabricates 30s
        val shortClip = SmartCanvasPolicy.automatic(8_000L, frames40.take(9), 30_000L)
        assertEquals(SmartCanvasPolicy.Clip(0L, 8_000L), shortClip)
    }

    @Test fun legacyMigrationAndLengthChangeRecalculatesSafelyAndDiagnosticIsPrivate() {
        assertEquals(SmartCanvasPolicy.DurationOption.S8, SmartCanvasPolicy.DurationOption.fromSeconds(null))
        assertEquals(SmartCanvasPolicy.DurationOption.S8, SmartCanvasPolicy.DurationOption.fromSeconds(99))
        assertEquals(SmartCanvasPolicy.DurationOption.S15, SmartCanvasPolicy.DurationOption.fromSeconds(15))
        assertEquals(SmartCanvasPolicy.DurationOption.S30, SmartCanvasPolicy.DurationOption.fromSeconds(30))

        // Legacy 8s choice at start=35_000 on D=40_000 recalculated for L=15_000 clamps start to 25_000
        val legacy = SmartCanvasPolicy.Choice("abc", 40_000L, 35_000L)
        val recalc = SmartCanvasPolicy.restore(legacy, "abc", 40_000L, 15_000L)
        assertEquals(SmartCanvasPolicy.Clip(25_000L, 40_000L), recalc)

        val diag = SmartCanvasPolicy.VisualDiagnostic("smart_canvas", 30, 8, "short_source")
        val text = diag.privateText()
        assertTrue(text.contains("req_s=30"))
        assertTrue(text.contains("eff_s=8"))
        assertTrue(text.contains("fallback=short_source"))
    }
}
