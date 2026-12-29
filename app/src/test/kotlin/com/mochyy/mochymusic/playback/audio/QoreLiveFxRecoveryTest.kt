package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.*
import com.mochyy.mochymusic.playback.CrossmixDirector
import com.mochyy.mochymusic.playback.QoreSessionTempo
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Suppress("DEPRECATION")
class QoreLiveFxRecoveryTest {
    private class Deck(val rate: Int) {
        val proc = CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
            flush()
            dynamicSessionMixer = true
            mixerSettings = QoreDjMixerSettings(beatMuted = true)
        }

        fun feed(ms: Long, duration: Int, amp: Int = 9000): IntArray {
            val start = ms * rate / 1000
            val count = duration * rate / 1000
            val buffer = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder())
            repeat(count) { i ->
                val phase = 2 * PI * (start + i) * 173.0 / rate
                buffer.putShort((amp * sin(phase)).toInt().toShort())
            }
            buffer.flip()
            proc.onInputTimestamp(ms * 1000L)
            proc.queueInput(buffer)
            val out = proc.output
            assertEquals(count * 2, out.remaining())
            return IntArray(count) { out.short.toInt() }
        }
    }

    @Test fun sourceClockUsesExactlyOneSpeedTransformation() {
        assertEquals(12000, sourceBeatFrames(250.0, 48000))
        assertEquals(11025, sourceBeatFrames(250.0, 44100))
        assertEquals(156.25, 12000.0 * 1000 / 48000 / 1.6, .00001)
        assertEquals(250.0, 11025.0 * 1000 / 44100, .00001)
    }

    @Test fun matchedAndCustomExtremeSpeedsNeverExceedCeiling() {
        QoreSessionTempo.boost = true
        try { matchedCeilingBody() } finally { QoreSessionTempo.boost = false }
    }
    private fun matchedCeilingBody() {
        for (a in listOf(.25f, 1f, 1.6f, 3f, 4f)) {
            for (b in listOf(.25f, 1f, 1.6f, 3f, 4f)) {
                for (factor in listOf(1f, 1.3f, 1.6f, 1.7f, 4f)) {
                    val pair = QoreSessionTempo.matched(a, b, factor, 4f)
                    assertTrue(pair.outgoing > 0f && pair.outgoing <= 1.06f + 1e-5f)
                    assertTrue(pair.incoming > 0f && pair.incoming <= 1.06f + 1e-5f)
                }
            }
        }
        assertEquals(1.06f, QoreSessionTempo.custom(4f), 0f)
        assertEquals(1.06f, QoreSessionTempo.Base, 0f)
    }

    @Test fun noGridDjPlanUsesContinuousOverlapWithoutChangingLegacyPlan() {
        val a = CrossmixTrackInput("a", 180_000L, null, null)
        val b = CrossmixTrackInput("b", 180_000L, null, null)
        val normal = CrossmixSettings(profile = CrossmixProfile.Original)
        val dj = CrossmixSettings(profile = CrossmixProfile.Performance)
        assertEquals(CrossmixPlanner.plan(a, b, normal),
            CrossmixPlanner.plan(a, b, normal, emptyList(), { 0f }, false))
        val plan = CrossmixPlanner.plan(a, b, dj, emptyList(), { 0f }, true)
        assertFalse(plan.beatMatched)
        assertTrue(plan.style.blendsBoth)
        assertEquals(1f, plan.inSpeed, 0f)
        assertEquals(1f, plan.outSpeed, 0f)
        for (rate in listOf(44100, 48000)) {
            val out = Deck(rate)
            val incoming = Deck(rate)
            val aStart = plan.outStartMs
            val bStart = plan.inMediaAt(0f).toLong()
            out.proc.arm(CrossmixDirector.renderScript(plan, CrossmixRole.Outgoing,
                aStart.toDouble(), 0L, true, 0, 0, false, sessionBaseEnabled = true))
            incoming.proc.arm(CrossmixDirector.renderScript(plan, CrossmixRole.Incoming,
                bStart.toDouble(), 0L, true, 0, 0, false, sessionBaseEnabled = true))
            val duration = (plan.outBeatMs * plan.lengthBeats).toInt()
            var simultaneous = 0
            for (ms in 0 until duration - 100 step 100) {
                val left = out.feed(aStart + ms, 100)
                val right = incoming.feed(bStart + ms, 100)
                simultaneous += left.indices.count { abs(left[it]) > 100 && abs(right[it]) > 100 }
                assertTrue(left.indices.all { abs(left[it] + right[it]) < 32767 })
            }
            assertTrue(simultaneous > rate / 2)
            assertTrue(out.proc.firstDryOverlapBeat.isFinite())
            assertTrue(incoming.proc.firstDryOverlapBeat.isFinite())
            assertFalse(out.proc.renderedBeatPlayer)
            assertFalse(incoming.proc.renderedBeatPlayer)
            out.proc.clear()
            incoming.proc.clear()
        }
    }

    @Test fun automaticFxActuallyChangePcmAndReturnToSourcePosition() {
        for (rate in listOf(44100, 48000)) {
            for (style in listOf(CrossmixStyle.EchoOut, CrossmixStyle.FilterSweep, CrossmixStyle.Backspin, CrossmixStyle.LoopRoll)) {
                val effected = Deck(rate)
                val clean = Deck(rate)
                effected.feed(0, 100)
                clean.feed(0, 100)
                assertTrue(effected.proc.scheduleAutomaticFx(42, style, 500.0, 1100.0))
                assertFalse(effected.proc.scheduleAutomaticFx(43, style, 500.0, 1200.0))
                assertNull(effected.proc.audibleIdleFxToken)
                var changed = 0
                for (ms in 100L until 3400L step 100L) {
                    val a = effected.feed(ms, 100)
                    val b = clean.feed(ms, 100)
                    if (ms < 1100L) assertArrayEquals(a, b)
                    changed += a.indices.count { abs(a[it] - b[it]) > 100 }
                    assertTrue(a.all { abs(it) < 32767 })
                }
                assertTrue(style.name, changed > rate / 10)
                assertEquals(42L, effected.proc.audibleIdleFxToken)
                assertArrayEquals(clean.feed(3400, 100), effected.feed(3400, 100))
            }
        }
    }

    @Test fun noGridRollRejectedAndCancellationBeforeSoundDoesNotConsume() {
        val deck = Deck(48000)
        deck.feed(0, 100)
        assertFalse(deck.proc.scheduleAutomaticFx(1, CrossmixStyle.LoopRoll, null, 1000.0))
        assertTrue(deck.proc.scheduleAutomaticFx(2, CrossmixStyle.EchoOut, null, 1000.0))
        deck.proc.cancelAutomaticFx()
        assertNull(deck.proc.audibleIdleFxToken)
        assertFalse(deck.proc.fxPreviewActive)
        val normal = Deck(48000)
        assertArrayEquals(normal.feed(100, 500), deck.feed(100, 500))
    }

    @Test fun fxFamiliesExcludeRecentAndReservedWithoutGridGuess() {
        val previous = MergeFxFamily.ECHO_RELEASE
        val reserved = MergeFxFamily.FILTER_BASS_SWAP
        for (seed in -20..20) {
            val style = CrossmixDjBrain.idleCreativeStyle(.9f, false, previous, reserved, seed)
                ?: error("missing eligible style")
            assertEquals(CrossmixStyle.Backspin, style)
            assertNotEquals(previous, MergeFxFamily.of(style))
            assertNotEquals(reserved, MergeFxFamily.of(style))
        }
        assertNull(CrossmixDjBrain.idleCreativeStyle(.3f, true, null, null, 0))
    }
}
