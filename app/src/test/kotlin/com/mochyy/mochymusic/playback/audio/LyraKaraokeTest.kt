package com.mochyy.mochymusic.playback.audio

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LyraKaraokeTest {
    @Test fun centerAttenuation() { assertEquals(1000, LyraCenterCut.centerDelta(1000, 1000, 1f)) }
    @Test fun sidePreserved() { assertEquals(0, LyraCenterCut.centerDelta(1000, -1000, 1f)) }
    @Test fun originalUnchanged() {
        val input = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        input.putShort(123).putShort(456).flip()
        assertNull(LyraKaraokeStage().process(input, 0f, 48000))
        assertEquals(0, input.position())
    }
    @Test fun clipsSafely() { assertEquals(32767.toShort(), LyraCenterCut.subtract(32767, -1000)) }
    @Test fun centerIsRemovedAfterRamp() {
        val input = ByteBuffer.allocateDirect(4000).order(ByteOrder.nativeOrder())
        repeat(1000) { input.putShort(1000).putShort(1000) }
        input.flip()
        val output = LyraKaraokeStage().process(input, 1f, 48000)!!
        assertEquals(4000, output.remaining())
        assertEquals(0.toShort(), output.getShort(3996))
    }
}
