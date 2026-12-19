package com.mochyy.mochymusic.playback

import org.junit.Assert.*
import org.junit.Test

class AdaptiveCrossmixPolicyTest {
    @Test fun capsAnEarlyFallback() {
        assertEquals(5000L, AdaptiveCrossmixPolicy.duration(180000, 150000, 1f)!!)
    }
    @Test fun shortensNearEnd() {
        assertEquals(2500L, AdaptiveCrossmixPolicy.duration(180000, 177500, 1f)!!)
    }
    @Test fun observesPlaybackSpeed() {
        assertEquals(2000L, AdaptiveCrossmixPolicy.duration(180000, 176000, 2f)!!)
    }
    @Test fun rejectsLateAndUnknownDuration() {
        assertNull(AdaptiveCrossmixPolicy.duration(180000, 179500, 1f))
        assertNull(AdaptiveCrossmixPolicy.duration(-1, 0, 1f))
    }
    @Test fun rejectsInvalidSpeedAndPosition() {
        assertNull(AdaptiveCrossmixPolicy.duration(180000, 1000, Float.NaN))
        assertNull(AdaptiveCrossmixPolicy.duration(180000, -1, 1f))
    }
    @Test fun rejectsDeckThatLostReadyBeforeLaunch() {
        assertNull(AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = false))
        assertEquals(AdaptiveCrossmixPolicy.LaunchBlocker.NOT_READY,
            AdaptiveCrossmixPolicy.launchBlocker(ready = false, hasError = false))
    }
    @Test fun refusesFailedDeckEvenIfItReportsReady() {
        assertEquals(AdaptiveCrossmixPolicy.LaunchBlocker.PLAYER_ERROR,
            AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = true))
    }
    @Test fun automaticMixNeedsConfiguredSupportedPcmButPlainFallbackDoesNot() {
        assertEquals(AdaptiveCrossmixPolicy.LaunchBlocker.AUDIO_NOT_READY,
            AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = false, audioReady = false))
        assertEquals(AdaptiveCrossmixPolicy.LaunchBlocker.AUDIO_UNSUPPORTED,
            AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = false, audioSupported = false))
        assertNull(AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = false))
    }
}
