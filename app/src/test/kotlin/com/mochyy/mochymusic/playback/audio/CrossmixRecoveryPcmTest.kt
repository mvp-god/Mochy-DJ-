package com.mochyy.mochymusic.playback.audio

import com.mochyy.mochymusic.playback.CrossmixDirector
import com.mochyy.mochymusic.crossmix.*
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

@Suppress("DEPRECATION")
class CrossmixRecoveryPcmTest {
    @get:org.junit.Rule val customBank: org.junit.rules.TestRule = QoreCustomBankFixture()
    private val preset = "dj_1"
    private val base = CrossmixTransitionAudioProcessor.Script(
        CrossmixRole.Outgoing, CrossmixStyle.SignatureEchoDrop, 0,
        8f, 0.0, 500.0, 500.0, 10f, 0.0, 0L, swapBeat = 4f,
        dropPresetId = preset,
    )

    private class Deck(val rate: Int = 16000, val channels: Int = 1) {
        val proc = CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            flush()
        }

        fun feed(ms: Int, duration: Int, amplitude: Int = 0): IntArray {
            val start = ms * rate / 1000
            val samples = duration * rate / 1000 * channels
            val input = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())
            repeat(samples) {
                val phase = 2 * PI * (start + it / channels) * 320 / rate
                input.putShort((amplitude * sin(phase)).toInt().toShort())
            }
            input.flip()
            proc.onInputTimestamp(ms * 1000L)
            proc.queueInput(input)
            val output = proc.output
            assertEquals(samples * 2, output.remaining())
            return IntArray(samples) { output.short.toInt() }
        }
    }

    @Test fun openingArrivesInStereoAndReleasesBypass() {
        val deck = Deck(44100, 2)
        deck.proc.scheduleOpening(1)
        assertFalse(deck.proc.canBypass())
        val pcm = deck.feed(0, 1200)
        assertTrue(pcm.max() > 1000)
        assertTrue(pcm.indices.step(2).all { pcm[it] == pcm[it + 1] })
        assertTrue(deck.proc.canBypass())
        assertEquals("dj_1", deck.proc.renderedDropId)
    }

    @Test fun openingTokenCannotReplayAfterCompletion() {
        val deck = Deck(48000)
        deck.proc.scheduleOpening(42)
        assertTrue(deck.feed(0, 1200).max() > 1000)
        deck.proc.scheduleOpening(42)
        assertTrue(deck.feed(1200, 250).all { it == 0 })
    }

    @Test fun cancellingSessionRemovesOpeningImmediately() {
        val deck = Deck()
        assertTrue(deck.proc.scheduleOpening(1))
        // dj_1 has a quiet recorded lead-in; cancel after its first audible transient.
        assertTrue(deck.feed(0, 500).max() > 1000)
        assertTrue(deck.proc.openingActive)
        deck.proc.cancelOpening()
        assertTrue(deck.proc.canBypass())
        assertTrue(deck.feed(500, 200).all { it == 0 })
    }

    @Test fun dropChangesFinalPcmOnlyAfterSwap() {
        val a = Deck()
        val b = Deck()
        a.proc.arm(base)
        b.proc.arm(base.copy(dropPresetId = null))
        assertArrayEquals(a.feed(1500, 500), b.feed(1500, 500))
        val withDrop = a.feed(2000, 700)
        val without = b.feed(2000, 700)
        assertTrue(withDrop.indices.count { abs(withDrop[it] - without[it]) > 100 } > 500)
        assertEquals(preset, a.proc.renderedDropId)
        assertTrue(a.proc.dropPeak > a.proc.dropRms && a.proc.dropRms > 0.005f)
    }

    @Test fun incomingDeckNeverDoublesDrop() {
        val deck = Deck()
        deck.proc.arm(base.copy(role = CrossmixRole.Incoming))
        deck.feed(2000, 750)
        assertNull(deck.proc.renderedDropId)
        assertTrue(deck.proc.renderedBeatPlayer)
    }

    @Test fun mutedDropMatchesNoDropExactly() {
        val a = Deck()
        val b = Deck()
        a.proc.arm(base.copy(dropGain = 0f))
        b.proc.arm(base.copy(dropPresetId = null))
        assertArrayEquals(a.feed(2000, 700), b.feed(2000, 700))
        assertNull(a.proc.renderedDropId)
    }

    @Test fun clearingArmedDropLeavesCleanMusic() {
        val deck = Deck()
        deck.proc.arm(base)
        deck.feed(2000, 100)
        deck.proc.clear()
        assertArrayEquals(Deck().feed(2100, 500, 20000), deck.feed(2100, 500, 20000))
    }

    @Test fun vocalSafetyRejectsDropButAllowsAtmosphere() {
        val deck = Deck()
        deck.proc.arm(base.copy(vocalSafe = true, style = CrossmixStyle.AtmosphericDrop))
        assertTrue(deck.feed(1200, 1600, 9000).max() > 500)
        assertNull(deck.proc.renderedDropId)
        assertTrue(deck.proc.renderedWet)
    }

    @Test fun unsupportedPresetCannotCreatePhantomDrop() {
        val deck = Deck()
        deck.proc.arm(base.copy(dropPresetId = "missing"))
        deck.feed(1800, 800)
        assertEquals(0f, deck.proc.dropPeak, 0f)
        assertNull(deck.proc.renderedDropId)
    }

    @Test fun allPresetsReachProcessorAndHaveDistinctOutput() {
        val deck = Deck()
        val fingerprints = mutableSetOf<Int>()
        for (item in CrossmixDjDrops.bank) {
            deck.proc.arm(base.copy(dropPresetId = item.id))
            fingerprints += deck.feed(2000, 1100).contentHashCode()
            assertEquals(item.id, deck.proc.renderedDropId)
            assertTrue(deck.proc.dropRms > 0.002f)
        }
        assertEquals((1..11).map { "dj_$it" }.toSet(), CrossmixDjDrops.bank.map { it.id }.toSet())
        assertEquals(11, fingerprints.size)
    }

    @Test fun echoContinuesWhenInputIsSilentAfterSwap() {
        val deck = Deck()
        deck.proc.arm(base.copy(dropPresetId = null, beatMatched = false))
        deck.feed(0, 2000, 17000)
        val tail = deck.feed(2000, 1000)
        assertTrue(tail.sliceArray(4000 until 8000).max() > 100)
        assertTrue(deck.proc.renderedWet)
    }

    @Test fun pairedDecksProduceSixDistinctContinuousBoundedMixes() {
        val fingerprints = mutableSetOf<Int>()
        for (style in CrossmixStyle.entries.filter { it.isPerformance }) {
            val a = Deck(48000)
            val b = Deck(48000)
            val plan = base.copy(style = style, dropPresetId = null)
            a.proc.arm(plan)
            b.proc.arm(plan.copy(role = CrossmixRole.Incoming))
            val out = a.feed(0, 4000, 32500)
            val incoming = b.feed(0, 4000, 32500)
            val sum = IntArray(out.size) { out[it] + incoming[it] }
            assertTrue(style.name, sum.all { abs(it) < 32767 })
            for (start in sum.indices step 4800) {
                assertTrue(style.name, (start until start + 4800).any { abs(sum[it]) > 100 })
            }
            assertTrue(a.proc.renderedEffect)
            fingerprints += sum.contentHashCode()
            a.proc.clear()
            b.proc.clear()
        }
        assertEquals(6, fingerprints.size)
    }
    private fun track(energy: Float = .55f, voice: Float = 0f) = TrackAnalysis(
        analyzedMs = 200_000, complete = true, bpm = 120f, bpmConfidence = .99f,
        beatsMs = LongArray(400) { it * 500L }, barBeats = IntArray(100) { it * 4 },
        sectionBars = intArrayOf(0, 8, 16), key = "8A", keyConfidence = 1f,
        leadingSilenceEndMs = 0, trailingSilenceStartMs = 200_000,
        energy = FloatArray(200) { energy }, bass = FloatArray(200) { .6f },
        brightness = FloatArray(200) { .5f }, vibe = Vibe(energy, .8f, .5f, .6f, false),
        vocal = FloatArray(200) { voice },
    )


    private fun hotPlan() = CrossmixPlanner.plan(
        CrossmixTrackInput("out", 200_000L, track(.8f), null),
        CrossmixTrackInput("in", 200_000L, track(.8f), null),
        CrossmixSettings(profile = CrossmixProfile.Performance, style = CrossmixStyle.DrumRollRelease),
    )

    @Test fun plannedPeakShortensMedia3PcmWhilePreservingTone() {
        val plan = hotPlan()
        val rate = 48000
        val sonic = SonicAudioProcessor()
        sonic.setSpeed(plan.tempoFactorAt(plan.lengthBeats * .5f) * plan.inSpeed)
        sonic.setPitch(1f)
        sonic.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        sonic.flush()
        val tone = ByteBuffer.allocateDirect(rate * 4).order(ByteOrder.nativeOrder())
        repeat(rate * 2) { tone.putShort((12000 * sin(2 * PI * it * 440 / rate)).toInt().toShort()) }
        tone.flip()
        sonic.queueInput(tone)
        sonic.queueEndOfStream()
        val pcm = sonic.output.asShortBuffer()
        val samples = pcm.remaining()
        val ratio = rate * 2.0 / samples
        val crossings = (1 until samples).count { pcm[it - 1] <= 0 && pcm[it] > 0 }
        val frequency = crossings.toDouble() * rate / samples
        println("Media3 Sonic ratio=$ratio toneHz=$frequency")
        assertTrue(ratio in 1.5..1.6)
        assertEquals(440.0, frequency, 5.0)
    }

    @Test fun plannerDirectorAndBothRenderersDeliverOneSpacedDrop() {
        val plan = hotPlan()
        fun render(role: CrossmixRole, count: Int): Pair<IntArray, String?> {
            val start = if (role == CrossmixRole.Outgoing) plan.outStartMs else plan.inMediaAt(0f).toLong()
            val script = CrossmixDirector.renderScript(plan, role, start.toDouble(), 0L, true, count, 0, false)
            val deck = Deck(48000)
            deck.proc.arm(script)
            val pcm = deck.feed(start.toInt(), (500 * plan.lengthBeats), 6000)
            return pcm to deck.proc.renderedDropId
        }
        val (a, drop) = render(CrossmixRole.Outgoing, 2)
        val (control, none) = render(CrossmixRole.Outgoing, 1)
        val (b, other) = render(CrossmixRole.Incoming, 2)
        assertNotNull(drop)
        assertNull(none)
        assertNull(other)
        assertTrue(b.any { abs(it) > 100 })
        assertTrue(a.indices.any { abs((a[it] + b[it]) - (control[it] + b[it])) > 100 })
        assertTrue(a.indices.all { abs(a[it] + b[it]) < 32767 })
    }

    @Test fun fifteenContinuousPlannedPairsAdvanceRotationOnlyOnRenderedFx() {
        val rotation = CrossmixPerformanceRotation()
        var previous: CrossmixStyle? = null
        repeat(15) { n ->
            val analysis = when (n % 5) {
                0 -> null
                1 -> track(.3f)
                2 -> track(.7f, .95f)
                else -> track(.85f)
            }
            val plan = CrossmixPlanner.plan(
                CrossmixTrackInput("track$n", 200_000L, analysis, null),
                CrossmixTrackInput("track${n+1}", 200_000L, analysis, null),
                CrossmixSettings(profile = CrossmixProfile.Performance), rotation.snapshot(),
            )
            val rate = if (n % 2 == 0) 44100 else 48000
            val channels = if (n % 3 == 0) 2 else 1
            val a = Deck(rate, channels)
            val b = Deck(rate, channels)
            fun arm(deck: Deck, role: CrossmixRole, start: Long) {
                deck.proc.arm(CrossmixDirector.renderScript(plan, role, start.toDouble(), 0L, true, 0, 0, false))
            }
            val startA = plan.outStartMs
            val startB = plan.inMediaAt(0f).toLong()
            arm(a, CrossmixRole.Outgoing, startA)
            arm(b, CrossmixRole.Incoming, startB)
            var peak = 0
            var overlap = 0
            val duration = (plan.outBeatMs * plan.effectiveLengthBeats).toInt()
            for (ms in 0..duration - 100 step 100) {
                val out = a.feed((startA + ms).toInt(), 100, 12000)
                val inc = b.feed((startB + ms).toInt(), 100, 12000)
                var block = 0
                for (i in out.indices) {
                    block = maxOf(block, abs(out[i] + inc[i]))
                    if (abs(out[i]) > 100 && abs(inc[i]) > 100) overlap++
                }
                assertTrue("pair=$n ${plan.style} t=$ms peak=$block", block in 101..32766)
                peak = maxOf(peak, block)
            }
            println("pair=$n ${plan.style} ${plan.fallbackReason} hz=$rate ch=$channels peak=$peak overlap=$overlap")
            assertTrue(overlap > rate / 20)
            assertTrue(a.proc.renderedEffect || b.proc.renderedEffect)
            if (analysis == null) assertFalse(plan.beatMatched)
            if (plan.style == previous) assertNotNull(plan.fallbackReason)
            rotation.record(plan.style)
            previous = plan.style
            a.proc.clear()
            b.proc.clear()
        }
    }
}
