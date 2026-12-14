package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SpeechLevelerTest {
    @Test fun quietSpeechIsRaisedWithinBound() {
        val leveler = SpeechLeveler(48000)
        val frame = shortArrayOf(1000, -1000)
        repeat(144000) { leveler.gain(frame) }
        val gain = leveler.gain(frame)
        assertTrue(gain > 1.5f)
        assertTrue(gain <= 3f)
    }

    @Test fun loudSpeechIsReduced() {
        val leveler = SpeechLeveler(48000)
        val frame = shortArrayOf(25000, -25000)
        repeat(48000) { leveler.gain(frame) }
        assertTrue(leveler.gain(frame) < .6f)
    }

    @Test fun silentGapsDoNotIncreaseGain() {
        val leveler = SpeechLeveler(48000)
        val before = leveler.gain(shortArrayOf(6000))
        val silence = shortArrayOf(0)
        repeat(48000) { assertEquals(before, leveler.gain(silence), 0f) }
    }

    @Test fun balancedLimiterPreservesHeadroomAtMaximumTrim() {
        val limiter = SpeechLimiter(12, 48000, balance = true)
        repeat(48000) {
            val frame = shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE)
            limiter.apply(frame)
            assertTrue(abs(frame[0].toInt()) <= SpeechLimiter.BalancedCeiling)
            assertTrue(abs(frame[1].toInt()) <= SpeechLimiter.BalancedCeiling)
        }
    }

    @Test fun balancedLimiterPreservesSilenceAndChannelSymmetry() {
        val limiter = SpeechLimiter(0, 48000, balance = true)
        val silence = shortArrayOf(0, 0)
        limiter.apply(silence)
        assertArrayEquals(shortArrayOf(0, 0), silence)
        val frame = shortArrayOf(4000, -4000)
        limiter.apply(frame)
        assertEquals(frame[0].toInt(), -frame[1].toInt())
    }
    @Test fun balancedVoiceConvergesToModeratelyHigherTarget() {
        val limiter = SpeechLimiter(0, 48000, balance = true)
        val frame = shortArrayOf(4000, -4000)
        repeat(144000) {
            frame[0] = 4000
            frame[1] = -4000
            limiter.apply(frame)
        }
        assertTrue(frame[0].toInt() in 5400..5750)
    }

    @Test fun manualTrimRaisesSpeechBelowThePeakLimit() {
        val flat = SpeechLimiter(0, 48000, balance = true)
        val raised = SpeechLimiter(3, 48000, balance = true)
        val a = shortArrayOf(4000)
        val b = shortArrayOf(4000)
        repeat(144000) {
            a[0] = 4000
            b[0] = 4000
            flat.apply(a)
            raised.apply(b)
        }
        assertTrue(b[0].toFloat() / a[0] in 1.38f..1.44f)
        assertTrue(b[0] <= SpeechLimiter.BalancedCeiling)
    }
}
