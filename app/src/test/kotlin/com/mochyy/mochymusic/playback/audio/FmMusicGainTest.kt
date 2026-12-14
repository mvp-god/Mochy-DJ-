package com.mochyy.mochymusic.playback.audio

import org.junit.Assert.*
import org.junit.Test

class FmMusicGainTest {
    @Test fun zeroIsSilentAndUnityIsExact() {
        for (sample in listOf(Short.MIN_VALUE, -1, 0, 1, Short.MAX_VALUE).map { it.toShort() }) {
            assertEquals(0, FmMusicGain.pcm16(sample, 0f).toInt())
            assertEquals(sample, FmMusicGain.pcm16(sample, 1f))
        }
    }

    @Test fun backgroundLevelIsBounded() {
        assertEquals(0f, FmMusicGain.percentGain(-1), 0f)
        assertEquals(.06f, FmMusicGain.percentGain(6), .000001f)
        assertEquals(.2f, FmMusicGain.percentGain(100), .000001f)
    }

    @Test fun positiveAndNegativePeaksAreAttenuatedWithoutClipping() {
        assertEquals(3277, FmMusicGain.pcm16(32767.toShort(), .1f).toInt())
        assertEquals(-3277, FmMusicGain.pcm16((-32768).toShort(), .1f).toInt())
        assertEquals(1000, FmMusicGain.pcm16(1000.toShort(), 2f).toInt())
    }

    @Test fun normalizationCannotOverpowerSpeech() {
        assertEquals(.06f, FmMusicGain.outputGain(.24f, .06f), .000001f)
        assertEquals(.02f, FmMusicGain.outputGain(.02f, .06f), .000001f)
    }

    @Test fun silenceAndRestorationAtOutput() {
        assertEquals(0f, FmMusicGain.outputGain(.8f, 0f), 0f)
        assertEquals(.8f, FmMusicGain.outputGain(.8f, 1f), 0f)
    }

    @Test fun invalidGainCannotCorruptPcm() {
        assertEquals(1000, FmMusicGain.pcm16(1000.toShort(), Float.NaN).toInt())
        assertEquals(1000, FmMusicGain.pcm16(1000.toShort(), Float.POSITIVE_INFINITY).toInt())
    }
}
