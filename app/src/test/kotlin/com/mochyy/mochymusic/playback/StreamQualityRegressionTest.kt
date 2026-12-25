package com.mochyy.mochymusic.playback

import com.mochyy.mochymusic.db.entities.FormatEntity
import org.junit.Assert.*
import org.junit.Test

class StreamQualityRegressionTest {
    @Test fun currentFormatOwnsItsBitrate() {
        assertEquals(127000, declaredBitrate(127000, 192000))
        assertEquals(96000, declaredBitrate(-1, 96000))
        assertNull(declaredBitrate(-1, 0))
    }

    @Test fun containersDoNotProveCodecOrResolution() {
        assertNull(StreamFacts.codecOf("audio/mp4"))
        assertNull(StreamFacts.codecOf("audio/webm"))
        assertEquals("OPUS", StreamFacts.codecOf("audio/webm", "opus"))
        assertEquals("AAC", StreamFacts.codecOf("audio/mp4", "mp4a.40.2"))
    }

    @Test fun unrelatedProviderCannotSupplyModuleBitrate() {
        val youtube = FormatEntity("fixture", 251, "audio/webm", "opus", 160000, 48000, 1000L, null, playbackUrl = null)
        assertEquals("FLAC · 44.1 kHz", StreamFacts("FLAC", 44100, true).describe(youtube))
        assertEquals("OPUS · 160 kbps", StreamFacts.of(youtube).describe(youtube))
    }
}
