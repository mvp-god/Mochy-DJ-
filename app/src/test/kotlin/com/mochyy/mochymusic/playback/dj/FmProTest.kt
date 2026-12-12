package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class FmProTest {
    private fun at(min: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 12, 10, min, 0)
        set(Calendar.MILLISECOND,0)
    }.timeInMillis

    @Test fun clockWaitsForBoundaryAndDoesNotRepeat() {
        val h = HourSchedule()
        assertFalse(h.tick(0, at(9)+59000, true,true,10,true))
        assertTrue(h.tick(1000, at(10), true,true,10,true))
        h.consumed()
        assertFalse(h.tick(2000, at(10)+1000, true,true,10,true))
    }
    @Test fun pausedClockDoesNotCatchUp() {
        val h = HourSchedule()
        h.tick(0, at(9)+59000, false,true,10,true)
        assertFalse(h.tick(1000, at(10), false,true,10,true))
        assertFalse(h.tick(2000, at(10)+1000, true,true,10,true))
    }
    @Test fun elapsedCountsOnlyPlayback() {
        val h = HourSchedule()
        h.tick(0, at(0), true,true,5,false)
        for (n in 1..149) assertFalse(h.tick(n*1000L, at(0)+n*1000L, true,true,5,false))
        h.tick(150000, at(0)+150000, false,true,5,false)
        h.tick(900000, at(15), true,true,5,false)
        for (n in 1..150) assertFalse(h.tick(900000+n*1000L, at(15)+n*1000L,true,true,5,false))
        assertTrue(h.tick(1051000, at(15)+151000,true,true,5,false))
    }
    @Test fun staleHourAndFailureRetry() {
        val h = HourSchedule()
        h.tick(0,at(9)+59000,true,true,10,true)
        assertTrue(h.tick(1000,at(10),true,true,10,true))
        h.failed(1000)
        assertFalse(h.pending(2000))
        assertTrue(h.pending(6000))
        assertFalse(h.pending(61000))
    }
    @Test fun positiveGainCannotClipAndNegativeGainReducesLevel() {
        val loud = shortArrayOf(32767, -32768)
        SpeechLimiter(12,48000).apply(loud)
        assertTrue(loud.all { kotlin.math.abs(it.toInt()) <= SpeechLimiter.Ceiling.toInt() })
        val quiet = shortArrayOf(10000, -10000)
        SpeechLimiter(-12,48000).apply(quiet)
        assertTrue(kotlin.math.abs(quiet[0].toInt() - 2512) <= 1)
        assertEquals(-quiet[0].toInt(),quiet[1].toInt())
    }
    @Test fun musicRampHasExactEndpointsAndNoOvershoot() {
        assertEquals(1f,SpeechLimiter.ramp(1f,.08f,0f),.00001f)
        assertEquals(.08f,SpeechLimiter.ramp(1f,.08f,1f),.00001f)
        assertEquals(.54f,SpeechLimiter.ramp(1f,.08f,.5f),.00001f)
    }
}
