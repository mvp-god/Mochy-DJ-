package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 A2 regression tests: real MP3 frame start-buffer verification (large ID3v2 prefix,
 * incomplete tail frame, short complete clip, delayed chunks) and pre-attenuation / abort-restore policy.
 */
class LyraProgressiveStartPolicyTest {

    private fun id3v2Tag(bodySize: Int): ByteArray {
        val out = ByteArray(10 + bodySize)
        out[0] = 'I'.code.toByte()
        out[1] = 'D'.code.toByte()
        out[2] = '3'.code.toByte()
        out[3] = 3
        out[4] = 0
        out[5] = 0
        out[6] = ((bodySize ushr 21) and 0x7F).toByte()
        out[7] = ((bodySize ushr 14) and 0x7F).toByte()
        out[8] = ((bodySize ushr 7) and 0x7F).toByte()
        out[9] = (bodySize and 0x7F).toByte()
        return out
    }

    /** Valid MPEG1 Layer-III 128 kbps 44.1 kHz frame (417 bytes = 26.12 ms). */
    private fun mpeg1L3Frame128k44k(): ByteArray {
        val frame = ByteArray(417)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFB.toByte() // MPEG1, Layer III, no CRC
        frame[2] = 0x90.toByte() // 128 kbps (idx 9), 44100 Hz (idx 0), padding 0
        frame[3] = 0x00.toByte()
        return frame
    }

    @Test fun largeId3PrefixAloneNeverTriggersProgressiveStart() {
        val id3Only = id3v2Tag(20_000)
        assertTrue(LyraProgressiveStreamPolicy.hasValidMp3Header(id3Only))
        assertEquals(20_010, LyraProgressiveStreamPolicy.parseId3v2Size(id3Only))
        assertEquals(0L, LyraProgressiveStreamPolicy.countDecodableMp3Ms(id3Only))
        assertFalse(LyraProgressiveStreamPolicy.hasStartBuffer(id3Only, streamFinished = false))
        assertFalse(LyraProgressiveStreamPolicy.hasStartBuffer(id3Only, streamFinished = true))
    }

    @Test fun incompleteMp3FrameIsIgnoredUntilCompleteBytesArrive() {
        val frame = mpeg1L3Frame128k44k()
        val partial = frame.copyOf(200)
        assertEquals(0L, LyraProgressiveStreamPolicy.countDecodableMp3Ms(partial))
        assertFalse(LyraProgressiveStreamPolicy.hasStartBuffer(partial, streamFinished = false))
    }

    @Test fun id3PlusTwelveCompleteFramesSatisfiesThreeHundredMsStartBuffer() {
        val id3 = id3v2Tag(16_384)
        val frame = mpeg1L3Frame128k44k()
        // 5 frames (~130 ms) -> still below 300 ms while streaming
        val fiveFrames = id3 + ByteArray(frame.size * 5) { frame[it % frame.size] }
        assertTrue(LyraProgressiveStreamPolicy.countDecodableMp3Ms(fiveFrames) in 125L..135L)
        assertFalse(LyraProgressiveStreamPolicy.hasStartBuffer(fiveFrames, streamFinished = false))
        // Short clip completed cleanly with 5 frames -> eligible immediately
        assertTrue(LyraProgressiveStreamPolicy.hasStartBuffer(fiveFrames, streamFinished = true))

        // 12 frames (~313 ms) -> satisfies progressive start buffer while still streaming
        val twelveFrames = id3 + ByteArray(frame.size * 12) { frame[it % frame.size] }
        assertTrue(LyraProgressiveStreamPolicy.countDecodableMp3Ms(twelveFrames) >= 300L)
        assertTrue(LyraProgressiveStreamPolicy.hasStartBuffer(twelveFrames, streamFinished = false))
    }

    @Test fun preAttenuationIsBoundedAndAbortBeforeAudibleRestoresGain() {
        assertEquals(120, FmLyraReliability.preAttenuationMs(100))
        assertEquals(200, FmLyraReliability.preAttenuationMs(400))
        assertEquals(220, FmLyraReliability.preAttenuationMs(800))

        // Aborted after pre-duck before audible onset -> MUST restore gain
        assertTrue(FmLyraReliability.shouldRestoreGainOnAbort(started = false, preDucked = true, ownsPause = false))
        // Already audible or owns pause -> do not clobber active state
        assertFalse(FmLyraReliability.shouldRestoreGainOnAbort(started = true, preDucked = true, ownsPause = false))
        assertFalse(FmLyraReliability.shouldRestoreGainOnAbort(started = false, preDucked = true, ownsPause = true))
        // First-frame PCM audible detection from position 0
        assertTrue(FmLyraReliability.signalReached(0L, 0L))
        assertTrue(FmLyraReliability.audibleSignal(shortArrayOf(0, 10, 48, 0)))
        assertFalse(FmLyraReliability.audibleSignal(shortArrayOf(0, 5, -10, 0)))
        assertTrue(FmLyraReliability.voiceStarted(advancing = true, pcmSignal = true, gain = 0.8f))
        assertFalse(FmLyraReliability.voiceStarted(advancing = false, pcmSignal = true, gain = 0.8f))
    }
}
