package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Suppress("DEPRECATION")
class CrossmixPerformanceAccentsTest {
    private val rate = 16_000
    private val beat = rate / 2

    private fun accent(style: CrossmixStyle, role: CrossmixRole = CrossmixRole.Outgoing) =
        CrossmixPerformanceAccents.prepare(role, style, rate, 500.0)

    @Test fun signatureHasOneCymbalAtTheSwap() {
        val hit = requireNotNull(accent(CrossmixStyle.SignatureEchoDrop))
        assertTrue((-beat until 0).all { hit.sample(it) == 0f })
        assertTrue((0 until beat).any { abs(hit.sample(it)) > 0.05f })
        assertEquals(0f, hit.sample(beat), 0f)
        for (style in CrossmixStyle.entries) assertNull(accent(style, CrossmixRole.Incoming))
        for (style in CrossmixStyle.entries.take(27)) assertNull(accent(style))
    }

    @Test fun cymbalMirrorsTheOriginalAndStaysBounded() {
        val hit = requireNotNull(accent(CrossmixStyle.ReverseCymbal))
        for (i in 0 until beat) {
            assertEquals(hit.sample(i), hit.sample(-1 - i), 0f)
            assertTrue(abs(hit.sample(i)) <= 0.16f)
        }
        assertTrue((-beat until 0).any { abs(hit.sample(it)) > 0.04f })
    }

    @Test fun drumRollDoublesSubdivisionsAndStopsAtTheSwap() {
        val hit = requireNotNull(accent(CrossmixStyle.DrumRollRelease))
        val attacks = (0 until 16).filter { step ->
            (0 until 96).any { abs(hit.sample(-2 * beat + step * beat / 8 + it)) > 0.005f }
        }
        assertEquals(listOf(0, 2, 4, 6) + (8..15), attacks)
        assertEquals(0f, hit.sample(0), 0f)
    }

    @Test fun loopResolvesWithADistinctImpactAndSweepsUseOnlyNativeReturns() {
        assertNull(accent(CrossmixStyle.ClubSweep))
        assertNull(accent(CrossmixStyle.AtmosphericDrop))
        val impact = requireNotNull(accent(CrossmixStyle.BeatLoopImpact))
        val hit = requireNotNull(accent(CrossmixStyle.SignatureEchoDrop))
        assertTrue((0 until beat).any { abs(impact.sample(it) - hit.sample(it)) > 0.08f })
    }

    private fun processor(style: CrossmixStyle, role: CrossmixRole, channels: Int) =
        CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            flush()
            val length = style.lengths.first()
            arm(CrossmixTransitionAudioProcessor.Script(
                role, style, 0, length.toFloat(), 0.0, 500.0, 500.0,
                length + 2f, 0.0, 0L, swapBeat = style.swapAt(length).toFloat(),
            ))
        }

    @Test fun allSixRespectPcmDurationAndJointCeilingOnCorrelatedPeaks() {
        val styles = CrossmixStyle.entries.filter { it.isPerformance }
        assertEquals(6, styles.size)
        for (style in styles) for (channels in 1..2) {
            val out = processor(style, CrossmixRole.Outgoing, channels)
            val inc = processor(style, CrossmixRole.Incoming, channels)
            val pcm = ByteBuffer.allocateDirect(256 * channels * 2).order(ByteOrder.nativeOrder())
            for (start in 0 until style.lengths.first() * beat step 256) {
                pcm.clear()
                repeat(256) { i ->
                    val v = (32_760 * sin(2 * PI * (start + i) * 210 / rate)).toInt().toShort()
                    repeat(channels) { pcm.putShort(v) }
                }
                for (deck in listOf(out, inc)) {
                    pcm.rewind()
                    deck.onInputTimestamp(start * 1_000_000L / rate)
                    deck.queueInput(pcm)
                }
                val a = out.output
                val b = inc.output
                assertEquals(pcm.capacity(), a.remaining())
                assertEquals(pcm.capacity(), b.remaining())
                while (a.hasRemaining()) assertTrue(style.label, abs(a.getShort() + b.getShort()) < 32_768)
            }
            assertTrue(out.renderedEffect && inc.renderedEffect)
            out.clear()
            inc.clear()
            assertFalse(out.renderedEffect || inc.renderedEffect)
        }
    }

    @Test fun flushCannotReplayTheAccentAndResetDropsEvidence() {
        val deck = processor(CrossmixStyle.ReverseCymbal, CrossmixRole.Outgoing, 1)
        val silence = ByteBuffer.allocateDirect(512)
        repeat(2) { pass ->
            deck.onInputTimestamp(2_000_000L)
            silence.rewind()
            deck.queueInput(silence)
            val result = deck.output
            assertEquals(pass == 0, (0 until 256).any { result.getShort() != 0.toShort() })
            deck.flush()
        }
        deck.reset()
        assertFalse(deck.renderedEffect)
    }
}
