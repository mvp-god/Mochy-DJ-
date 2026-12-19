package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SpeechMasteringTest {
    @Test fun profilesAreSafeAndUnknownValuesUseAdaptive() {
        assertEquals(SpeechMasteringProfile.ADAPTIVE, SpeechMasteringProfile.from(null))
        assertEquals(SpeechMasteringProfile.ADAPTIVE, SpeechMasteringProfile.from("invalid"))
        assertEquals(SpeechMasteringProfile.NATURAL, SpeechMasteringProfile.from("natural"))
        assertTrue(SpeechMasteringProfile.entries.all { it.ceiling / 32768f + .2f < 1f })
    }

    @Test fun softVoiceAtMaximumTrimGainsPresenceWithoutChangingPeakSafety() {
        val original = SpeechLimiter(12, 24000, balance = true)
        val improved = SpeechLimiter(12, 24000, balance = true, profile = SpeechMasteringProfile.ADAPTIVE)
        val oldRms = measure(original, 1300)
        val newRms = measure(improved, 1300)
        assertTrue("Expected more usable gain on quiet recordings", newRms > oldRms * 1.15)
        assertTrue(newRms < SpeechMasteringProfile.ADAPTIVE.ceiling)
    }

    @Test fun naturalHasOnlyManualTrimBelowCeiling() {
        val natural = SpeechLimiter(0, 24000, profile = SpeechMasteringProfile.NATURAL)
        val frame = shortArrayOf(4000)
        repeat(24000) {
            frame[0] = 4000
            natural.apply(frame)
            assertEquals(4000, frame[0].toInt())
        }
    }

    @Test fun profileRadioIncreasesPresenceOverNatural() {
        val natural = SpeechLimiter(0, 24000, profile = SpeechMasteringProfile.NATURAL)
        val radio = SpeechLimiter(0, 24000, profile = SpeechMasteringProfile.RADIO)
        assertTrue(measure(radio, 2400) > measure(natural, 2400) * 1.4)
    }

    @Test fun transientAndManualTrimCannotCrossLinkedProfileCeiling() {
        SpeechMasteringProfile.entries.forEach { profile ->
            val limiter = SpeechLimiter(12, 48000, profile = profile, channels = 2)
            val frame = shortArrayOf(0, 0)
            repeat(48000) { i ->
                val amplitude = if (i % 3000 == 0) 32767 else (10000 * sin(i * .1)).toInt()
                frame[0] = amplitude.toShort()
                frame[1] = (-amplitude).toShort()
                limiter.apply(frame)
                assertTrue(abs(frame[0].toInt()) <= profile.ceiling)
                assertEquals(frame[0].toInt(), -frame[1].toInt())
            }
        }
    }

    @Test fun digitalSilenceStaysSilentAcrossProfiles() {
        SpeechMasteringProfile.entries.forEach { profile ->
            val limiter = SpeechLimiter(12, 16000, profile = profile)
            val frame = shortArrayOf(0)
            repeat(16000) { limiter.apply(frame); assertEquals(0, frame[0].toInt()) }
        }
    }

    private fun measure(limiter: SpeechLimiter, amplitude: Int): Double {
        var energy = 0.0
        val frame = shortArrayOf(0)
        repeat(48000) { i ->
            frame[0] = (amplitude * sin(2 * PI * 650 * i / 24000)).toInt().toShort()
            limiter.apply(frame)
            if (i >= 24000) energy += frame[0].toDouble() * frame[0].toDouble()
        }
        return sqrt(energy / 24000)
    }
}
