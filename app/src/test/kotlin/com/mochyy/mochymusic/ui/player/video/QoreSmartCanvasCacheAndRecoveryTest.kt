package com.mochyy.mochymusic.ui.player.video

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class QoreSmartCanvasCacheAndRecoveryTest {

    @Test
    fun cacheLimitOptionsAndDefaultAreStrictlyEnforced() {
        assertEquals(200, QoreSmartCanvasPreferences.DefaultCacheLimitMiB)
        assertEquals(listOf(100, 200, 500, 1024), QoreSmartCanvasPreferences.AllowedCacheLimitsMiB)
        assertEquals(500, QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(500))
        assertEquals(200, QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(9999))
    }

    @Test
    fun dedicatedCacheDirectoryNeverCollidesWithLegacyCanvasOrAudioDownloads() {
        assertNotEquals(QoreSmartCanvasCache.LEGACY_CANVAS_DIR_NAME, QoreSmartCanvasCache.CACHE_DIR_NAME)
        assertEquals("qore_smart_canvas_cache", QoreSmartCanvasCache.CACHE_DIR_NAME)
    }

    @Test
    fun errorRecoveryClassifiesMedia3ErrorsAndBoundsRetriesWithArtworkFallback() {
        val decoderStep = QoreVisualErrorRecovery.decide(
            errorCode = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            recoveryAttemptsSoFar = 0,
            canStepDownQuality = true,
            surfaceAttached = true,
            sessionReleased = false,
        )
        assertEquals(QoreVisualErrorCategory.DECODER, decoderStep.category)
        assertEquals(QoreVisualRecoveryAction.STEP_DOWN_QUALITY, decoderStep.action)

        val connExhausted = QoreVisualErrorRecovery.decide(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            recoveryAttemptsSoFar = QoreVisualErrorRecovery.MaxRecoveryAttempts,
            canStepDownQuality = false,
            surfaceAttached = true,
            sessionReleased = false,
        )
        assertEquals(QoreVisualErrorCategory.CONNECTION, connExhausted.category)
        assertEquals(QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, connExhausted.action)
        assertNotNull(connExhausted.fallbackReason)

        val surfaceDetached = QoreVisualErrorRecovery.decide(
            errorCode = PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
            recoveryAttemptsSoFar = 0,
            canStepDownQuality = false,
            surfaceAttached = false,
            sessionReleased = false,
        )
        assertEquals(QoreVisualErrorCategory.SURFACE, surfaceDetached.category)
        assertEquals(QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, surfaceDetached.action)

        val lifecycleIgnored = QoreVisualErrorRecovery.decide(
            errorCode = PlaybackException.ERROR_CODE_UNSPECIFIED,
            recoveryAttemptsSoFar = 0,
            canStepDownQuality = false,
            surfaceAttached = false,
            sessionReleased = true,
        )
        assertEquals(QoreVisualErrorCategory.LIFECYCLE, lifecycleIgnored.category)
        assertEquals(QoreVisualRecoveryAction.IGNORE_STALE_LIFECYCLE, lifecycleIgnored.action)
    }
}
