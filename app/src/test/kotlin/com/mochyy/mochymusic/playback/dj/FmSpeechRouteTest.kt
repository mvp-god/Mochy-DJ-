package com.mochyy.mochymusic.playback.dj
import org.junit.Assert.*
import org.junit.Test
class FmSpeechRouteTest {
    @Test fun sameUsbDeviceCanSpeak() { assertTrue(SpeechRouteGuard.matches(7,7)) }
    @Test fun changedDeviceInvalidatesSpeech() { assertFalse(SpeechRouteGuard.matches(7,11)) }
    @Test fun unplugAndReplugInvalidateOldSpeech() {
        assertFalse(SpeechRouteGuard.matches(7,null))
        assertFalse(SpeechRouteGuard.matches(null,8))
    }
    @Test fun defaultRouteAndRetryBeforeSpeech() {
        assertTrue(SpeechRouteGuard.matches(null,null))
        val gate = DjAnnouncementGate()
        gate.observe("song")
        assertTrue(gate.canStart(1000,0))
        gate.interrupted(1000)
        assertFalse(gate.canStart(1200,0))
        assertTrue(gate.canStart(1500,0))
    }
}
