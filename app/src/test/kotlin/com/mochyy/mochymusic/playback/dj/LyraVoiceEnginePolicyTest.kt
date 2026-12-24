package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class LyraVoiceEnginePolicyTest {

    @Test
    fun upcomingHourWallMsTriggersWithinPrestageLeadWindow() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 4, 50)
            set(Calendar.MILLISECOND, 0)
        }
        val expectedSlot = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 5, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val upcoming = LyraTimeSync.upcomingHourWallMs(cal.timeInMillis, intervalMinutes = 5, clockMode = true)
        assertEquals(expectedSlot, upcoming)
    }

    @Test
    fun upcomingHourWallMsReturnsNullOutsideLeadWindowOrWhenDisabled() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 4, 20)
            set(Calendar.MILLISECOND, 0)
        }
        assertNull(LyraTimeSync.upcomingHourWallMs(cal.timeInMillis, intervalMinutes = 5, clockMode = true))
        val close = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 4, 55)
            set(Calendar.MILLISECOND, 0)
        }
        assertNull(LyraTimeSync.upcomingHourWallMs(close.timeInMillis, intervalMinutes = 5, clockMode = false))
    }

    @Test
    fun timeSyncRegeneratesWhenMinuteCrossesBoundaryAndStopsAtMaxRefreshes() {
        val min1505 = 15 * 60L + 5L
        val wall1505 = min1505 * 60_000L + 10_000L
        val wall1506 = (min1505 + 1L) * 60_000L + 2_000L

        assertTrue(LyraTimeSync.isMinuteCurrent(min1505, wall1505))
        assertFalse(LyraTimeSync.isMinuteCurrent(min1505, wall1506))

        assertFalse(LyraTimeSync.shouldRegenerateClock(min1505, wall1505, pendingStillValid = true, refreshCount = 0))
        assertTrue(LyraTimeSync.shouldRegenerateClock(min1505, wall1506, pendingStillValid = true, refreshCount = 0))
        assertFalse(LyraTimeSync.shouldRegenerateClock(min1505, wall1506, pendingStillValid = true, refreshCount = 1))
        assertFalse(LyraTimeSync.shouldRegenerateClock(min1505, wall1506, pendingStillValid = false, refreshCount = 0))
    }

    @Test
    fun timeSyncFormatsRealMinuteAccurately() {
        val wall1506 = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 6, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val shortText = LyraTimeSync.shortClockFor(wall1506)
        val phraseText = LyraTimeSync.clockPhraseFor(wall1506)
        assertNotNull(shortText)
        assertTrue(shortText.isNotBlank())
        assertEquals("las 3 y 6", phraseText)
    }

    @Test
    fun smartSpeechAssignsExpectedPriorityHierarchy() {
        assertEquals(LyraSmartSpeech.Priority.CRITICAL, LyraSmartSpeech.priorityOf(FmIntervention.GREETING))
        assertEquals(LyraSmartSpeech.Priority.CRITICAL, LyraSmartSpeech.priorityOf(FmIntervention.SONG, opening = true))
        assertEquals(LyraSmartSpeech.Priority.HIGH, LyraSmartSpeech.priorityOf(FmIntervention.SONG))
        assertEquals(LyraSmartSpeech.Priority.HIGH, LyraSmartSpeech.priorityOf(FmIntervention.HOUR))
        assertEquals(LyraSmartSpeech.Priority.MEDIUM, LyraSmartSpeech.priorityOf(FmIntervention.CONTEXT))
        assertEquals(LyraSmartSpeech.Priority.MEDIUM, LyraSmartSpeech.priorityOf(FmIntervention.FACT))
        assertEquals(LyraSmartSpeech.Priority.NORMAL, LyraSmartSpeech.priorityOf(FmIntervention.WEATHER))
        assertEquals(LyraSmartSpeech.Priority.NORMAL, LyraSmartSpeech.priorityOf(FmIntervention.NEWS))
    }

    @Test
    fun smartSpeechDefersOverVocalsWithinBoundedWindowOnly() {
        assertTrue(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.HOUR, "adaptive", acousticQuiet = false, dueAgeMs = 2_000L))
        assertFalse(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.HOUR, "adaptive", acousticQuiet = false, dueAgeMs = 8_000L))
        assertTrue(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.CONTEXT, "adaptive", acousticQuiet = false, dueAgeMs = 6_000L))
        assertFalse(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.CONTEXT, "adaptive", acousticQuiet = false, dueAgeMs = 12_000L))
        assertFalse(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.CONTEXT, "adaptive", acousticQuiet = true, dueAgeMs = 1_000L))
        assertFalse(LyraSmartSpeech.shouldDeferForVocals(FmIntervention.CONTEXT, "overlay", acousticQuiet = false, dueAgeMs = 1_000L))
    }

    @Test
    fun smartSpeechSelectPeriodicPrefersHigherPriorityAndSupportsAging() {
        val now = 100_000L
        val since = mapOf(
            FmIntervention.WEATHER to 95_000L,
            FmIntervention.CONTEXT to 96_000L,
            FmIntervention.HOUR to 97_000L,
        )
        assertEquals(
            FmIntervention.HOUR,
            LyraSmartSpeech.selectPeriodic(listOf(FmIntervention.WEATHER, FmIntervention.CONTEXT, FmIntervention.HOUR), since, now),
        )
        assertEquals(
            FmIntervention.CONTEXT,
            LyraSmartSpeech.selectPeriodic(listOf(FmIntervention.WEATHER, FmIntervention.CONTEXT), since, now),
        )
    }

    @Test
    fun progressiveStreamValidatesId3AndMpegSyncHeadersOnly() {
        assertTrue(LyraProgressiveStreamPolicy.hasValidMp3Header(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03)))
        assertTrue(LyraProgressiveStreamPolicy.hasValidMp3Header(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)))
        assertFalse(LyraProgressiveStreamPolicy.hasValidMp3Header("<html>error".toByteArray()))
        assertFalse(LyraProgressiveStreamPolicy.hasValidMp3Header(byteArrayOf(0x00, 0x01)))
    }

    @Test
    fun progressiveStreamActivatesOnlyForUncachedSinglePartFishCloud() {
        assertTrue(LyraProgressiveStreamPolicy.shouldUseProgressive("fish", singlePart = true, hasCacheHit = false, hasStagedHit = false))
        assertFalse(LyraProgressiveStreamPolicy.shouldUseProgressive("android", singlePart = true, hasCacheHit = false, hasStagedHit = false))
        assertFalse(LyraProgressiveStreamPolicy.shouldUseProgressive("fish", singlePart = false, hasCacheHit = false, hasStagedHit = false))
        assertFalse(LyraProgressiveStreamPolicy.shouldUseProgressive("fish", singlePart = true, hasCacheHit = true, hasStagedHit = false))
        assertFalse(LyraProgressiveStreamPolicy.shouldUseProgressive("fish", singlePart = true, hasCacheHit = false, hasStagedHit = true))
    }

    @Test
    fun progressiveStreamMinStartThresholdIsReasonable() {
        assertTrue(LyraProgressiveStreamPolicy.MinStartBytes in 8_192L..65_536L)
    }
}
