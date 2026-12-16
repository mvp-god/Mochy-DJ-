package com.mochyy.mochymusic.playback.dj
import org.junit.Assert.*
import org.junit.Test
class FmOutputRecoveryPolicyTest {
    @Test fun staleVolumeIsDetectedAfterRelease() { assertTrue(FmSpeechWindow.needsReconcile(false,1f,true,false,false,.06f,.7f)) }
    @Test fun stableVolumeNeedsNoWrite() { assertFalse(FmSpeechWindow.needsReconcile(false,1f,true,false,false,.7f,.7f)) }
    @Test fun fadeIsNotOverridden() { assertFalse(FmSpeechWindow.needsReconcile(false,1f,true,true,false,.1f,.7f)); assertFalse(FmSpeechWindow.mayApplyVolume(true,false,false,1f)) }
    @Test fun plainCrossfadeIsNotOverridden() { assertFalse(FmSpeechWindow.needsReconcile(false,1f,true,false,true,.1f,.7f)); assertFalse(FmSpeechWindow.mayApplyVolume(false,true,false,1f)) }
    @Test fun armedCrossmixAllowsUnityNotNewDucking() { assertTrue(FmSpeechWindow.mayApplyVolume(false,false,true,1f)); assertFalse(FmSpeechWindow.mayApplyVolume(false,false,true,.2f)) }
    @Test fun manualMuteIsPreserved() { assertFalse(FmSpeechWindow.needsReconcile(false,1f,true,false,false,0f,0f)) }
}
