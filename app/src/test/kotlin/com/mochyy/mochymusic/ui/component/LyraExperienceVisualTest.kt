package com.mochyy.mochymusic.ui.component

import org.junit.Assert.*
import org.junit.Test

class LyraExperienceVisualTest {
    @Test fun holdAndDragAreMutuallyExclusive() {
        assertTrue(LyraFloatingPolicy.isHold(3f,3f,8f))
        assertTrue(LyraFloatingPolicy.isDrag(7f,7f,8f))
        assertFalse(LyraFloatingPolicy.isDrag(0f,0f,8f))
        assertEquals(3000L,LyraHoldPolicy.DURATION_MS)
    }
    @Test fun positionIsNormalizedAndClamped() {
        assertEquals(.6f,LyraFloatingPolicy.shift(.5f,10f,100f),.001f)
        assertEquals(1f,LyraFloatingPolicy.shift(.9f,30f,100f),.001f)
        assertEquals(0f,LyraFloatingPolicy.shift(.1f,-50f,100f),.001f)
    }
    @Test fun changingSkinOrOrientationKeepsRelativePosition() {
        val p = LyraFloatingPolicy.shift(.5f,30f,300f)
        assertEquals(180f,p*300f,.001f)
        assertEquals(360f,p*600f,.001f)
    }
    @Test fun degenerateLayoutNeverProducesNan() {
        assertEquals(.5f,LyraFloatingPolicy.shift(Float.NaN,0f,0f),.001f)
        assertEquals(.2f,LyraFloatingPolicy.shift(.2f,40f,0f),.001f)
        assertEquals(.55f,LyraFloatingPolicy.fraction(Float.NaN,.55f),.001f)
    }
    @Test fun dimensionsAndOpacityAreBounded() {
        assertEquals(56,LyraFloatingPolicy.size(8))
        assertEquals(48,LyraFloatingPolicy.size(48))
        assertEquals(.55f,LyraFloatingPolicy.opacity(.1f),.001f)
        assertEquals(1f,LyraFloatingPolicy.opacity(2f),.001f)
    }
    @Test fun microphoneEnvelopeIsBounded() {
        assertNull(LyraWavePolicy.microphone(Float.NaN))
        assertEquals(0f,LyraWavePolicy.microphone(-30f)!!,.001f)
        assertEquals(1f,LyraWavePolicy.microphone(30f)!!,.001f)
    }
    @Test fun speakingAndListeningRespondToSignal() {
        assertTrue(LyraWavePolicy.amplitude("Speaking",1f)>LyraWavePolicy.amplitude("Speaking",0f))
        assertTrue(LyraWavePolicy.amplitude("Listening",.8f)>LyraWavePolicy.amplitude("Listening",.1f))
    }
    @Test fun absentVoiceSignalDoesNotFakeWave() {
        for (state in listOf("Listening", "Speaking")) {
            assertEquals(0f,LyraWavePolicy.amplitude(state,null),.001f)
            assertEquals(0f,LyraWavePolicy.amplitude(state,Float.NaN),.001f)
            assertEquals(0f,LyraWavePolicy.amplitude(state,0f),.001f)
        }
    }
    @Test fun silentAndIdleDoNotReactToStaleSignal() {
        assertEquals(LyraWavePolicy.amplitude("Silent",null),LyraWavePolicy.amplitude("Silent",1f),.001f)
        assertEquals(LyraWavePolicy.amplitude("Idle",null),LyraWavePolicy.amplitude("Idle",1f),.001f)
        assertTrue(LyraWavePolicy.amplitude("Silent",null)<LyraWavePolicy.amplitude("Idle",null))
    }
}
