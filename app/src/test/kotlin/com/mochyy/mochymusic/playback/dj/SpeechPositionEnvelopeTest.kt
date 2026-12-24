package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class SpeechPositionEnvelopeTest {
    @Test fun decodedAheadBucketsUseActualMediaPositionNotLatestSample() {
        val meter = SpeechPositionEnvelope(1000)
        repeat(40) { meter.recordFrame(0) }
        repeat(40) { meter.recordFrame(8192) }
        repeat(40) { meter.recordFrame(32768) }
        assertEquals(0f, meter.levelAt(10)!!, .001f)
        assertEquals(.5f, meter.levelAt(50)!!, .001f)
        assertEquals(1f, meter.levelAt(110)!!, .001f)
        assertNull(meter.levelAt(120))
    }
    @Test fun silenceIsPublishedButUnprocessedPositionsStayUnknown() {
        val meter = SpeechPositionEnvelope(1000)
        repeat(20) { meter.recordFrame(0) }
        assertTrue(meter.hasFrames)
        assertNull(meter.levelAt(0))
        meter.finish()
        assertEquals(0f, meter.levelAt(0)!!, .001f)
        assertNull(meter.levelAt(41))
    }
    @Test fun peakUsesActualSamplesAndBucketBoundary() {
        val meter = SpeechPositionEnvelope(1000)
        repeat(39) { meter.recordFrame(0) }
        meter.recordFrame(2048)
        assertEquals(.25f, meter.levelAt(39)!!, .001f)
        assertNull(meter.levelAt(40))
    }
    @Test fun storageIsBoundedAndInvalidPositionsAreUnavailable() {
        val meter = SpeechPositionEnvelope(25)
        repeat(1600) { meter.recordFrame(32768) }
        assertEquals(1f, meter.levelAt(59_999)!!, .001f)
        assertNull(meter.levelAt(60_000))
        assertNull(meter.levelAt(-1))
        assertNull(SpeechPositionEnvelope(0).levelAt(0))
    }
}
