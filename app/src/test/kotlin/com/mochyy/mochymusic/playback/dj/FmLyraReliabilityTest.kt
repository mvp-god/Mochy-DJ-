package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmLyraReliabilityTest {
    @Test fun neuralVocalsAreOnlyABoundedPreferenceForClock() {
        assertTrue(FmLyraReliability.deferClockForVocals("adaptive", false, 7_999))
        assertFalse(FmLyraReliability.deferClockForVocals("adaptive", false, 8_000))
        assertFalse(FmLyraReliability.deferClockForVocals("adaptive", null, 0))
        assertFalse(FmLyraReliability.deferClockForVocals("overlay", false, 0))
    }
    @Test fun shortClockHasSmallerWindowThanSong() {
        assertEquals(2200L, FmLyraReliability.estimatedSpeechMs(false,false,true))
        assertEquals(4000L, FmLyraReliability.estimatedSpeechMs(true,false,true))
    }
    @Test fun adaptiveIntroUsesQuietEvidenceWithoutTimedLyrics() {
        assertTrue(FmLyraReliability.introFits("adaptive", false,true,2000))
        assertFalse(FmLyraReliability.introFits("adaptive", false,true,46_000))
        assertFalse(FmLyraReliability.introFits("adaptive", true,false,2000))
        assertTrue(FmLyraReliability.introFits("adaptive", true,null,2000))
    }
    @Test fun strictIntroStillHonorsTimedBoundary() {
        assertFalse(FmLyraReliability.introFits("intro",false,true,0))
        assertTrue(FmLyraReliability.introFits("intro",true,false,0))
    }
    @Test fun explicitRequestRespectsGateAndIntentionalSkip() {
        assertTrue(FmLyraReliability.songEligible(true,false,false,true,true))
        assertFalse(FmLyraReliability.songEligible(true,true,false,true,false))
        assertFalse(FmLyraReliability.songEligible(true,true,true,true,true))
        assertFalse(FmLyraReliability.songEligible(false,false,false,true,true))
    }
    @Test fun unheardRequestIsNeverAcknowledged() {
        assertFalse(FmLyraReliability.requestConsumed(false,false))
        assertTrue(FmLyraReliability.requestConsumed(true,false))
        assertTrue(FmLyraReliability.requestConsumed(false,true))
    }
    @Test fun onlyUnheardFishSpeechMayBeRetriedOnSameSafeTrack() {
        assertTrue(FmLyraReliability.canRetryUnheard(false,true,true,true))
        assertFalse(FmLyraReliability.canRetryUnheard(true,true,true,true))
        assertFalse(FmLyraReliability.canRetryUnheard(false,false,true,true))
        assertFalse(FmLyraReliability.canRetryUnheard(false,true,false,true))
        assertFalse(FmLyraReliability.canRetryUnheard(false,true,true,false))
    }
    @Test fun silentPcmDoesNotAcknowledgeSpeech() {
        assertFalse(FmLyraReliability.audibleSignal(shortArrayOf(0, 1, -23)))
        assertTrue(FmLyraReliability.audibleSignal(shortArrayOf(0, 24)))
        assertTrue(FmLyraReliability.audibleSignal(shortArrayOf(Short.MIN_VALUE)))
    }
    @Test fun audioProgressSignalAndGainMustAllBePresent() {
        assertTrue(FmLyraReliability.voiceStarted(true,true,0.2f))
        assertFalse(FmLyraReliability.voiceStarted(true,false,1f))
        assertFalse(FmLyraReliability.voiceStarted(false,true,1f))
        assertFalse(FmLyraReliability.voiceStarted(true,true,0f))
        assertFalse(FmLyraReliability.voiceStarted(true,true,Float.NaN))
    }
    @Test fun openingTimeoutMayRetryButServerBackoffIsPreserved() {
        assertEquals(10_000L, FmLyraReliability.retryMs(0,null,0,true,true))
        assertEquals(FishCachePolicy.retryMs(429,"90",0), FmLyraReliability.retryMs(429,"90",0,true,true))
        assertEquals(FishCachePolicy.retryMs(401,null,0), FmLyraReliability.retryMs(401,null,0,true,true))
        assertEquals(FishCachePolicy.retryMs(0,null,0), FmLyraReliability.retryMs(0,null,0,false,true))
    }
    @Test fun queuedPcmFromAfterASilentPrefixDoesNotOpenClockDuck() {
        assertFalse(FmLyraReliability.signalReached(null, 2_000L))
        assertFalse(FmLyraReliability.signalReached(1_600L, 1_599L))
        assertTrue(FmLyraReliability.signalReached(1_600L, 1_600L))
        assertFalse(FmLyraReliability.voiceStarted(false, true, 1f))
    }
    @Test fun measuredClockNeedsAStartupReserveAndBriefAttack() {
        assertFalse(FmSpeechWindow.fits(115_000L,120_000L,null,1f,3_000L + FmLyraReliability.ClockStartupReserveMs,400L,800L))
        assertTrue(FmSpeechWindow.fits(110_000L,120_000L,null,1f,3_000L + FmLyraReliability.ClockStartupReserveMs,400L,800L))
        assertEquals(100, FmLyraReliability.clockAttackMs(100))
        assertEquals(200, FmLyraReliability.clockAttackMs(400))
        assertEquals(200, FmLyraReliability.clockAttackMs(1500))
    }
    @Test fun clockDeferredAtHandoffRemainsDueUntilSuccessfulPlayback() {
        val h = HourSchedule(240_000L)
        val slot = HourSchedule.clockSlot(1_700_000_000_000L,5)
        h.tick(0,slot+299_000,true,true,5,true)
        assertTrue(h.tick(1_000,slot+300_000,true,true,5,true))
        assertFalse(FmSpeechWindow.fits(118_000L,120_000L,null,1f,3_000L,400L,800L))
        assertTrue(h.pending(1_000))
        assertTrue(h.tick(7_000,slot+306_000,true,true,5,true))
        assertTrue(FmSpeechWindow.fits(2_000L,120_000L,null,1f,3_000L,400L,800L))
        h.consumed()
        assertFalse(h.pending(7_000))
    }
    @Test fun clockBoundaryWhileBufferingKeepsOneDueEvent() {
        val h = HourSchedule()
        val slot = HourSchedule.clockSlot(1_700_000_000_000L,5)
        assertFalse(h.tick(0,slot+299_000,true,true,5,true))
        assertTrue(h.tick(1000,slot+300_000,false,true,5,true,keepPending=true))
        assertTrue(h.tick(2000,slot+301_000,false,true,5,true,keepPending=true))
        assertEquals(1000L,h.pendingAge(2000))
        assertTrue(h.tick(3000,slot+302_000,true,true,5,true))
        h.consumed()
        assertFalse(h.pending(3000))
    }
    @Test fun realUserPauseCancelsPendingClock() {
        val h = HourSchedule()
        val slot = HourSchedule.clockSlot(1_700_000_000_000L,5)
        h.tick(0,slot+299_000,true,true,5,true)
        assertTrue(h.tick(1000,slot+300_000,true,true,5,true))
        assertFalse(h.tick(2000,slot+301_000,false,true,5,true,keepPending=false))
        assertFalse(h.tick(3000,slot+302_000,true,true,5,true))
    }
    @Test fun relativeClockCountsActualPlaybackNotOwnedPause() {
        val h = HourSchedule()
        h.tick(0,0,true,true,5,false)
        for (i in 1L..299L) assertFalse(h.tick(i*1000, i*1000,true,true,5,false))
        for (i in 300L..308L) assertFalse(h.tick(i*1000,i*1000,false,true,5,false,keepPending=true))
        assertFalse(h.tick(309_000,309_000,true,true,5,false))
        assertTrue(h.tick(310_000,310_000,true,true,5,false))
    }
    @Test fun songOpeningExpiresIndependentlyOfProviderBackoff() {
        assertTrue(FmLyraReliability.songWindow(12_000, false, false))
        assertFalse(FmLyraReliability.songWindow(12_001, false, false))
        assertFalse(FmLyraReliability.songWindow(30_000, false, false))
        assertFalse(FmLyraReliability.songWindow(-1, false, false))
    }
    @Test fun boundedCrossmixHandoffAndExplicitOpeningRemainEligible() {
        assertTrue(FmLyraReliability.songWindow(18_000, false, true))
        assertFalse(FmLyraReliability.songWindow(18_001, false, true))
        assertTrue(FmLyraReliability.songWindow(0, true, false))
    }
    @Test fun arrivalWindowIsIndependentOfSongPositionAndBoundedBySession() {
        assertFalse(FmLyraReliability.songWindow(100_000L, false, false))
        assertTrue(FmLyraReliability.arrivalWindow(true, 2_000L, 21_000L))
        assertFalse(FmLyraReliability.arrivalWindow(false, 2_000L, 21_000L))
        assertFalse(FmLyraReliability.arrivalWindow(true, 21_001L, 21_000L))
        assertFalse(FmLyraReliability.arrivalWindow(true, 0L, 0L))
    }
}
