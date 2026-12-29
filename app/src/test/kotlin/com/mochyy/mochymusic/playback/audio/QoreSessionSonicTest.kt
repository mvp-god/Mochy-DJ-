package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.mochyy.mochymusic.playback.QoreSessionTempo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

/** Uses the real Media3 audio processor, including duration and tone, not speed labels. */
class QoreSessionSonicTest {
    private fun measure(speed: Float): Pair<Double, Double> {
        val rate = 48_000
        val samples = rate * 4
        val sonic = SonicAudioProcessor()
        sonic.setSpeed(speed)
        sonic.setPitch(1f)
        sonic.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        sonic.flush()
        val tone = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())
        repeat(samples) { tone.putShort((12_000 * sin(2 * PI * it * 440 / rate)).toInt().toShort()) }
        tone.flip()
        sonic.queueInput(tone)
        sonic.queueEndOfStream()
        val pcm = sonic.output.asShortBuffer()
        val n = pcm.remaining()
        val crossings = (1 until n).count { pcm[it - 1] <= 0 && pcm[it] > 0 }
        return samples.toDouble() / n to crossings.toDouble() * rate / n
    }
    @Test fun trueBaseTempoChangesPcmDurationWithoutChangingPitch() {
        val (ratio, hz) = measure(1.05f)
        assertEquals(1.05, ratio, .025)
        assertEquals(440.0, hz, 5.0)
    }
    @Test fun absolutePeakOfMatchedPairAndOriginalPitch() {
        QoreSessionTempo.boost = true
        val pair = try { QoreSessionTempo.matched(1.04f, 1f, 1.55f, 1.55f) } finally { QoreSessionTempo.boost = false }
        assertTrue(pair.outgoing <= 1.06f + 1e-5f)
        val a = measure(pair.outgoing)
        val b = measure(pair.incoming)
        assertTrue(a.first in 1.03..1.09)
        assertEquals(1.04, a.first / b.first, .03)
        assertEquals(440.0, a.second, 5.0)
        assertEquals(440.0, b.second, 5.0)
    }
}
