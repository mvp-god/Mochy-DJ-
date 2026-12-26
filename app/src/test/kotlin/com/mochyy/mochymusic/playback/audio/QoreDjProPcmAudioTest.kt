package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class QoreDjProPcmAudioTest {

    private class TestDeck(val rate: Int = 48_000, val channels: Int = 2) {
        val proc = CrossmixTransitionAudioProcessor()
        init {
            proc.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            proc.flush()
            proc.setOutputGain(1f)
        }

        fun feed(startMs: Int, durationMs: Int, amp: Int = 6_000, freqHz: Double = 220.0): IntArray {
            val frames = (rate.toLong() * durationMs / 1_000L).toInt()
            val out = IntArray(frames * channels)
            var written = 0
            var frameIdx = 0
            val block = 512
            while (frameIdx < frames) {
                val n = minOf(block, frames - frameIdx)
                val tsUs = (startMs.toLong() * 1_000L) + (frameIdx.toLong() * 1_000_000L / rate)
                proc.onInputTimestamp(tsUs)
                val buf = ByteBuffer.allocateDirect(n * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) {
                    val t = (frameIdx + i).toDouble() / rate
                    val sample = (sin(2.0 * PI * freqHz * t) * amp).roundToInt().coerceIn(-32768, 32767).toShort()
                    repeat(channels) { buf.putShort(sample) }
                }
                buf.flip()
                proc.queueInput(buf)
                val res = proc.output
                while (res.remaining() >= 2 && written < out.size) {
                    out[written++] = res.short.toInt()
                }
                frameIdx += n
            }
            return out
        }
    }

    private fun rms(pcm: IntArray): Double {
        if (pcm.isEmpty()) return 0.0
        var sum = 0.0
        for (s in pcm) sum += s.toDouble() * s.toDouble()
        return sqrt(sum / pcm.size)
    }

    // --- T04: Slip-Mode Scratch DSP ---

    @Test fun scratchCursorStaysWithinHistoryBoundsAcrossAllPatterns() {
        val minRead = 1000.0
        val maxRead = 48_000.0
        val anchor = 45_000.0
        for (pattern in 0..3) {
            val positions = (0..100).map { step ->
                QoreScratchCursor.readPosition(anchor, step / 100f, 12_000.0, pattern, minRead, maxRead)
            }
            assertTrue(positions.all { it in minRead..maxRead })
            assertTrue("Expected reciprocating excursion for pattern $pattern", positions.max() - positions.min() > 4_000.0)
        }
    }

    @Test fun scratchFaderEnvelopeHasSoftClickFreeEdgesAndBoundedGain() {
        for (pattern in 0..3) {
            assertEquals(0f, QoreScratchCursor.faderGain(0f, pattern), 0.001f)
            assertEquals(0f, QoreScratchCursor.faderGain(1f, pattern), 0.001f)
            for (step in 0..100) {
                val g = QoreScratchCursor.faderGain(step / 100f, pattern)
                assertTrue(g in 0f..1f)
            }
            assertTrue(QoreScratchCursor.faderGain(0.5f, pattern) > 0.1f)
        }
    }

    @Test fun backspinVariation2RendersRealScratchPcmWithoutClipping() {
        val deck = TestDeck(48_000, 2)
        val script = CrossmixTransitionAudioProcessor.Script(
            role = CrossmixRole.Outgoing,
            performanceMode = true,
            energy = 0.8f,
            vocalSafe = false,
            beatMatched = true,
            style = CrossmixStyle.Backspin,
            variation = 2,
            lengthBeats = 8f,
            anchorMs = 2_000.0,
            mediaPerBeatMs = 500.0,
            musicalBeatMs = 500.0,
            endBeat = 10f,
            calibrationMs = 0.0,
            calibrationNanos = 0L,
        )
        deck.proc.arm(script)
        val pcm = deck.feed(0, 6_500, amp = 14_000)
        val dry = TestDeck(48_000, 2).feed(0, 6_500, amp = 14_000)
        assertTrue(pcm.all { it in -32768..32767 })
        // Scratch region (beats 6..8 -> 5000..6000 ms) must diverge audibly from straight dry sine
        val scratchStart = (48_000 * 5.0 * 2).toInt()
        val scratchEnd = (48_000 * 5.8 * 2).toInt()
        var diffSum = 0.0
        for (i in scratchStart until scratchEnd) {
            val d = (pcm[i] - dry[i]).toDouble()
            diffSum += d * d
        }
        val diffRms = sqrt(diffSum / (scratchEnd - scratchStart))
        assertTrue("Expected audible scratch divergence, got diffRms=$diffRms", diffRms > 1_000.0)
    }

    // --- T05: BeatPlayer 2.0 Multi-Bar Phrases ---

    @Test fun beatPlayerRendersDistinctMultiBarPatternsWithoutNanOrClipping() {
        val bp = CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.ClubSweep, 48_000, 500.0, 0.75f, false)!!
        val patterns = listOf("club", "latin", "chill", "build")
        val hashes = mutableSetOf<Int>()
        for (pat in patterns) {
            val buf = FloatArray(48_000 * 2) { i ->
                bp.phraseSample(i.toLong(), 16, pat, 0.25f, 1f)
            }
            assertTrue("Expected finite samples for $pat", buf.all { it.isFinite() })
            assertTrue("Expected audible energy for $pat", buf.any { abs(it) > 0.05f })
            hashes += buf.contentHashCode()
        }
        assertEquals(4, hashes.size)
    }

    @Test fun shortEightAndSixteenPulseIdlePhrasesRenderAudiblePcm() {
        for (pulses in listOf(8, 16)) {
            val deck = TestDeck(48_000, 2)
            assertTrue(deck.proc.scheduleIdleBeat(pulses.toLong(), 0.0, 500.0, pulses, "latin", 0.7f, false, 1f))
            val pcm = deck.feed(0, 2_000, amp = 8_000)
            assertTrue(deck.proc.idleBeatRendered)
            assertEquals("latin", deck.proc.idleBeatPattern)
            assertTrue(deck.proc.layerTelemetry().beat.rms > 0.01f)
            assertTrue(pcm.all { it in -32768..32767 })
        }
    }

    // --- T06: 5-Family Synthesized Drops & Preview vs Session Separation ---

    @Test fun all24DropPresetsSynthesizeDistinctBoundedWaveformsAt48k() {
        val hashes = mutableSetOf<Int>()
        for (preset in CrossmixDjDrops.bank) {
            val pcm = CrossmixDjDrops.synthesize(preset, 48_000)
            assertTrue(pcm.isNotEmpty())
            assertTrue(pcm.all { it.isFinite() && abs(it) <= 1.0f })
            assertTrue("Drop ${preset.id} must be audible", pcm.any { abs(it) > 0.05f })
            hashes += pcm.contentHashCode()
        }
        assertEquals(24, hashes.size)
    }

    @Test fun manualPreviewNeverPollutesSessionDropIdWhileSettingLastPreviewDropId() {
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.schedulePreview(11L, "club_airhorn_triple", 1f))
        deck.feed(0, 1_000)
        assertNull("Manual preview must not populate sessionDropId", deck.proc.sessionDropId)
        assertEquals("club_airhorn_triple", deck.proc.lastPreviewDropId)
        assertEquals("club_airhorn_triple", deck.proc.renderedDropId)
        assertTrue(deck.proc.lastPreviewRms > 0.005f)
        assertTrue(deck.proc.lastPreviewPeak > 0.02f)
    }

    @Test fun automaticOpeningPopulatesSessionDropIdAndNotLastPreviewDropId() {
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleOpening(22L, "identity_qore_opening", 1f))
        deck.feed(0, 1_200)
        assertEquals("identity_qore_opening", deck.proc.sessionDropId)
        assertNull("Automatic opening must not populate lastPreviewDropId", deck.proc.lastPreviewDropId)
        assertTrue(deck.proc.sessionDropRms > 0.005f)
    }

    @Test fun transitionDropScalesWithDjIntensity() {
        fun renderDropRms(intensity: Float): Float {
            val deck = TestDeck(48_000, 2)
            val script = CrossmixTransitionAudioProcessor.Script(
                role = CrossmixRole.Outgoing,
                performanceMode = true,
                energy = 0.8f,
                vocalSafe = false,
                beatMatched = true,
                dropPresetId = "party_horn_up",
                voicePresence = "unknown",
                djIntensity = intensity,
                style = CrossmixStyle.ClubSweep,
                variation = 0,
                lengthBeats = 8f,
                anchorMs = 0.0,
                mediaPerBeatMs = 500.0,
                musicalBeatMs = 500.0,
                endBeat = 10f,
                calibrationMs = 0.0,
                calibrationNanos = 0L,
            )
            deck.proc.arm(script)
            deck.feed(0, 3_500, amp = 8_000)
            return deck.proc.layerTelemetry().drop.rms
        }
        val silent = renderDropRms(0f)
        val medium = renderDropRms(0.4f)
        val full = renderDropRms(1.0f)
        assertEquals(0f, silent, 0.0001f)
        assertTrue("Expected full ($full) > medium ($medium) > 0", full > medium && medium > 0.001f)
    }

    // --- T07: Master Mixer Headroom on Loud Mastered Music ---

    @Test fun loudMasteredMusicStillDeliversAudibleBeatWithoutClipping() {
        // Amplitude 26_000 / 32_768 ≈ 0.793 simulates loud mastered pop/EDM track
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleIdleBeat(1L, 0.0, 500.0, 16, "club", 0.85f, false, 1f))
        val pcm = deck.feed(0, 2_000, amp = 26_000)
        val meter = deck.proc.layerTelemetry()
        assertTrue(pcm.all { it in -32768..32767 })
        assertTrue("Master peak must stay <= 1.0", meter.master.peak <= 1.0f)
        // Old (1 - |dry|) formula crushed beats to near-zero on loud music; soft limiter preserves audibility
        assertTrue("Expected audible beat RMS on loud music, got ${meter.beat.rms}", meter.beat.rms > 0.04f)
    }

    @Test fun loudMasteredMusicStillDeliversAudibleDropWithoutClipping() {
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleOpening(77L, "club_sub_drop", 1f))
        val pcm = deck.feed(0, 1_000, amp = 26_000)
        val meter = deck.proc.layerTelemetry()
        assertTrue(pcm.all { it in -32768..32767 })
        assertTrue(meter.master.peak <= 1.0f)
        assertTrue("Expected audible drop RMS on loud music, got ${meter.drop.rms}", meter.drop.rms > 0.04f)
    }

    @Test fun jointLoudIdleBeatAndDropRemainFiniteAndUnclipped() {
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleIdleBeat(3L, 0.0, 500.0, 16, "build", 1f, false, 1.2f))
        assertTrue(deck.proc.scheduleOpening(4L, "club_airhorn_triple", 1.2f))
        val pcm = deck.feed(0, 1_500, amp = 30_000)
        assertTrue(pcm.all { it in -32768..32767 })
        assertTrue(deck.proc.layerTelemetry().master.peak <= 1.0f)
        assertTrue(rms(pcm) > 10_000.0)
    }

    // --- T01: Clean Cancellation / Zero Leak ---

    @Test fun cancellingIdleBeatAndOpeningRestoresBitExactDryPassthrough() {
        val deck = TestDeck(48_000, 2)
        val control = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleIdleBeat(9L, 0.0, 500.0, 32, "club", 0.8f, false, 1f))
        assertTrue(deck.proc.scheduleOpening(9L, "identity_qore_opening", 1f))
        deck.proc.cancelIdleBeat()
        deck.proc.cancelOpening()
        val after = deck.feed(0, 1_000, amp = 10_000)
        val dry = control.feed(0, 1_000, amp = 10_000)
        assertTrue("Expected bit-exact dry passthrough after cancel", after.contentEquals(dry))
    }

    @Test fun vocalSafeChillPatternIsSofterThanInstrumentalClubPattern() {
        val clubDeck = TestDeck(48_000, 2)
        val chillDeck = TestDeck(48_000, 2)
        clubDeck.proc.scheduleIdleBeat(1L, 0.0, 500.0, 16, "club", 0.8f, vocalSafe = false, intensity = 1f)
        chillDeck.proc.scheduleIdleBeat(2L, 0.0, 500.0, 16, "chill", 0.4f, vocalSafe = true, intensity = 1f)
        clubDeck.feed(0, 2_000, amp = 10_000)
        chillDeck.feed(0, 2_000, amp = 10_000)
        val clubRms = clubDeck.proc.layerTelemetry().beat.rms
        val chillRms = chillDeck.proc.layerTelemetry().beat.rms
        assertTrue("Expected chill ($chillRms) > 0.003 and softer than club ($clubRms)", chillRms > 0.003f && chillRms < clubRms)
    }

    @Test fun latinAndPartyAndClubAndChillAndIdentityFamiliesHaveDistinctSpectralSignatures() {
        val reps = listOf(
            CrossmixDjDrops.bank.first { it.family == CrossmixDjDrops.Family.PARTY },
            CrossmixDjDrops.bank.first { it.family == CrossmixDjDrops.Family.LATIN },
            CrossmixDjDrops.bank.first { it.family == CrossmixDjDrops.Family.CLUB },
            CrossmixDjDrops.bank.first { it.family == CrossmixDjDrops.Family.CHILL },
            CrossmixDjDrops.bank.first { it.family == CrossmixDjDrops.Family.IDENTITY },
        )
        val zeroCrossings = reps.map { preset ->
            val pcm = CrossmixDjDrops.synthesize(preset, 48_000)
            var zc = 0
            for (i in 1 until pcm.size) if ((pcm[i - 1] < 0f) != (pcm[i] < 0f)) zc++
            zc
        }
        assertEquals("All 5 families should have distinct zero-crossing counts", 5, zeroCrossings.distinct().size)
    }

    @Test fun mono44100IdleBeatAndDropRenderCleanlyWithoutOverflow() {
        val deck = TestDeck(44_100, 1)
        assertTrue(deck.proc.scheduleIdleBeat(5L, 0.0, 480.0, 16, "club", 0.7f, false, 1f))
        assertTrue(deck.proc.scheduleOpening(5L, "party_horn_up", 1f))
        val pcm = deck.feed(0, 1_200, amp = 24_000)
        assertTrue(pcm.all { it in -32768..32767 })
        assertTrue(deck.proc.layerTelemetry().beat.rms > 0.02f)
        assertTrue(deck.proc.layerTelemetry().drop.rms > 0.02f)
    }

    @Test fun intensityZeroDisablesIdleBeatAndPreviewScheduling() {
        val deck = TestDeck(48_000, 2)
        assertFalse(deck.proc.schedulePreview(1L, "party_horn_up", intensity = 0f))
        assertFalse(deck.proc.scheduleOpening(1L, "identity_qore_opening", intensity = 0f))
    }

    @Test fun beatPlayerPrepareRejectsInvalidRatesAndTempos() {
        assertNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.ClubSweep, 4_000, 500.0))
        assertNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.ClubSweep, 48_000, 100.0))
        assertNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.SilkBlend, 48_000, 500.0))
        assertNotNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.ClubSweep, 48_000, 500.0))
    }

    @Test fun renderDropMonotonicCursorNeverReplaysConsumedTransient() {
        val preset = CrossmixDjDrops.bank.first()
        val drop = RenderDrop(preset, token = 1L, startFrame = 0, rate = 48_000)
        val first = drop.sample(100, 1f)
        val replay = drop.sample(50, 1f)
        assertEquals(0f, replay, 0f)
        assertTrue(first.isFinite())
    }

    @Test fun masterBalanceCoordinatedDuckGainPreventsCorrelatedClipping() {
        val duck = CrossmixMasterBalance.coordinatedDuckGain(0.85f, 0.85f)
        assertTrue((0.85f + 0.85f) * duck <= CrossmixMasterBalance.JointCeiling + 0.01f)
        assertEquals(1f, CrossmixMasterBalance.coordinatedDuckGain(0.30f, 0.30f), 0.001f)
    }

    @Test fun masterBalanceLimiterRatioReturnsExactPostToPreRatio() {
        assertEquals(0.8f, CrossmixMasterBalance.limiterRatio(1.0f, 0.8f), 0.0001f)
        assertEquals(1.0f, CrossmixMasterBalance.limiterRatio(0f, 0f), 0.0001f)
    }

    @Test fun masterBalanceCombineLayersPreservesWetWhenDryFadesToZero() {
        val out = CrossmixMasterBalance.combineLayers(dry = 0.8f, wet = 0.3f, percussion = 0.1f, dryGain = 0f, dryTaper = 0f, wetTailGain = 1f)
        assertEquals(0.4f, out, 0.0001f)
    }

    @Test fun scratchCursorHandlesNarrowWindowGracefully() {
        val pos = QoreScratchCursor.readPosition(500.0, 0.5f, 4.0, 0, 100.0, 600.0)
        assertTrue(pos in 100.0..600.0)
    }

    @Test fun previewAfterOpeningDoesNotEraseOpeningTokenGuard() {
        val deck = TestDeck(48_000, 2)
        assertTrue(deck.proc.scheduleOpening(100L, "identity_qore_opening", 1f))
        deck.feed(0, 1_300)
        assertTrue(deck.proc.openingRenderedFor(100L))
        assertTrue(deck.proc.schedulePreview(200L, "latin_brass_stab", 1f))
        deck.feed(1_300, 800)
        assertTrue(deck.proc.openingRenderedFor(100L))
        assertFalse(deck.proc.scheduleOpening(100L, "identity_qore_opening", 1f))
    }
}
