package com.mochyy.mochymusic.ui.player.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreSmartCanvasPolicyTest {

    @Test
    fun durationModesProduceExpectedClipBounds() {
        val cfg15 = QoreSmartCanvasConfig(enabled = true, durationMode = QoreSmartCanvasDurationMode.LOOP_15)
        val plan = QoreSmartCanvasPolicy.planClip(cfg15, sourceDurationMs = 180_000L)
        assertTrue(plan.usesClipping)
        assertFalse(plan.adaptedToShortSource)
        assertEquals(15_000L, plan.effectiveDurationMs)
        assertEquals(0L, plan.startPositionUs)
        assertEquals(15_000_000L, plan.endPositionUs)
    }

    @Test
    fun shortSourceVideoAdaptsWithoutClippingPastDuration() {
        val cfg30 = QoreSmartCanvasConfig(enabled = true, durationMode = QoreSmartCanvasDurationMode.LOOP_30)
        val plan = QoreSmartCanvasPolicy.planClip(cfg30, sourceDurationMs = 12_000L)
        assertFalse(plan.usesClipping)
        assertTrue(plan.adaptedToShortSource)
        assertEquals(12_000L, plan.effectiveDurationMs)
        assertNull(plan.endPositionUs)
    }

    @Test
    fun fullModeDisablesClippingAndPreservesFullDuration() {
        val cfgFull = QoreSmartCanvasConfig(enabled = true, durationMode = QoreSmartCanvasDurationMode.FULL)
        val plan = QoreSmartCanvasPolicy.planClip(cfgFull, sourceDurationMs = 210_000L)
        assertFalse(plan.usesClipping)
        assertEquals(210_000L, plan.effectiveDurationMs)
    }

    @Test
    fun autoModeShortensLoopAndLowersQualityUnderThermalOrPowerSaver() {
        val cfg = QoreSmartCanvasConfig(
            enabled = true,
            durationMode = QoreSmartCanvasDurationMode.AUTO,
            qualityMode = QoreSmartCanvasQualityMode.AUTO,
            autoOptimize = true,
        )
        val thermalPlan = QoreSmartCanvasPolicy.planClip(cfg, sourceDurationMs = 180_000L, powerSaver = false, thermalStatus = 2)
        assertEquals(15_000L, thermalPlan.effectiveDurationMs)

        assertEquals(360, QoreSmartCanvasPolicy.resolveMaxVideoLines(cfg, powerSaver = true, thermalStatus = 0, highVisualCapability = true))
        assertEquals(480, QoreSmartCanvasPolicy.resolveMaxVideoLines(cfg, powerSaver = false, thermalStatus = 2, highVisualCapability = true))
        assertEquals(720, QoreSmartCanvasPolicy.resolveMaxVideoLines(cfg, powerSaver = false, thermalStatus = 0, highVisualCapability = true))
    }

    @Test
    fun independentModeNeverMovesVideoOnAudioSeek() {
        val independent = QoreSmartCanvasConfig(enabled = true, syncWithTrack = false)
        val synced = QoreSmartCanvasConfig(enabled = true, syncWithTrack = true)
        assertFalse(QoreSmartCanvasPolicy.shouldAudioSeekMoveVisual(independent))
        assertTrue(QoreSmartCanvasPolicy.shouldAudioSeekMoveVisual(synced))
    }

    @Test
    fun youtubeAndDrmSourcesAreNeverAuthorizedForDiskCaching() {
        val yt = QoreSmartCanvasPolicy.evaluateSourceAuthorization(
            uriString = "https://rr3---sn-example.googlevideo.com/videoplayback?id=123",
            sourceAuthorizesCaching = true,
            isDrmProtected = false,
        )
        assertFalse(yt.canCacheToDisk)
        assertTrue(yt.canClipLoop)
        assertEquals("ORIGIN_DISALLOWS_DISK_CACHE", yt.reason)

        val drm = QoreSmartCanvasPolicy.evaluateSourceAuthorization(
            uriString = "https://cdn.authorized.example/loop.mp4",
            sourceAuthorizesCaching = true,
            isDrmProtected = true,
        )
        assertFalse(drm.canCacheToDisk)
        assertFalse(drm.canClipLoop)

        val authorized = QoreSmartCanvasPolicy.evaluateSourceAuthorization(
            uriString = "https://cdn.authorized.example/canvas.mp4",
            sourceAuthorizesCaching = true,
            isDrmProtected = false,
        )
        assertTrue(authorized.canCacheToDisk)
        assertTrue(authorized.canClipLoop)
    }
}
