package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmSpeechWindowTest {
    @Test fun rejectsTwoSecondsBeforeEnd() {
        assertFalse(FmSpeechWindow.fits(118000,120000,null,1f,6000,400,800))
    }
    @Test fun checksPlannedCrossmixNotJustTrackEnd() {
        assertFalse(FmSpeechWindow.fits(96000,180000,100000,1f,6000,400,800))
    }
    @Test fun acceptsSafeWindow() {
        assertTrue(FmSpeechWindow.fits(30000,180000,100000,1f,10000,400,800))
    }
    @Test fun respectsPlaybackSpeed() {
        assertFalse(FmSpeechWindow.fits(90000,100000,null,2f,6000,400,800))
    }
    @Test fun allowsLiveStreamWithUnknownDuration() {
        assertTrue(FmSpeechWindow.fits(90000,-9223372036854775807L,null,1f,6000,400,800))
    }
    @Test fun rejectsAlreadyPassedBoundary() {
        assertFalse(FmSpeechWindow.fits(100001,180000,100000,1f,6000,400,800))
    }
    @Test fun canceledFmCanRestoreDuringCrossmix() {
        assertTrue(FmSpeechWindow.mayApplyVolume(false,false,true,1f))
        assertFalse(FmSpeechWindow.mayApplyVolume(false,false,true,.06f))
    }
    @Test fun respectsOtherVolumeOwners() {
        assertFalse(FmSpeechWindow.mayApplyVolume(true,false,true,1f))
        assertFalse(FmSpeechWindow.mayApplyVolume(false,true,false,1f))
        assertTrue(FmSpeechWindow.mayApplyVolume(false,false,false,.06f))
    }
}
