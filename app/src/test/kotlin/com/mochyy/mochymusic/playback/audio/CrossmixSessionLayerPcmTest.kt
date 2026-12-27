package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

@Suppress("DEPRECATION")
class CrossmixSessionLayerPcmTest {
    @get:org.junit.Rule val customBank: org.junit.rules.TestRule = QoreCustomBankFixture()
    private class Deck(val rate: Int = 16000, val channels: Int = 1) {
        val proc = CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            flush()
        }
        fun feed(ms: Int, duration: Int, amp: Int = 10000): IntArray {
            val n = duration * rate / 1000 * channels
            val input = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            repeat(n) { i ->
                val value = (amp * sin(2 * PI * (ms.toLong() * rate / 1000 + i / channels) * 317 / rate)).toInt()
                input.putShort(value.toShort())
            }
            input.flip()
            proc.onInputTimestamp(ms * 1000L)
            proc.queueInput(input)
            val out = proc.output
            assertEquals(n * 2, out.remaining())
            return IntArray(n) { out.short.toInt() }
        }
    }
    private val script = CrossmixTransitionAudioProcessor.Script(
        CrossmixRole.Outgoing, CrossmixStyle.SignatureEchoDrop, 0, 8f,
        0.0, 500.0, 500.0, 10f, 0.0, 0L, swapBeat = 4f,
        dropPresetId = "dj_1",
    )
    private fun rms(pcm: IntArray) = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)

    @Test fun fullEightBarsOnIdleMediaClockWithoutAnArmedTransition() {
        val deck = Deck()
        assertTrue(deck.proc.scheduleIdleBeat(1, 1000.0, 500.0, 32))
        assertFalse(deck.proc.canBypass())
        assertArrayEquals(Deck().feed(0, 1000), deck.feed(0,1000))
        for (ms in 1000 until 17000 step 1000) {
            val withBeat = deck.feed(ms, 1000)
            val base = Deck().feed(ms, 1000)
            assertTrue("Missing beat at $ms", withBeat.indices.any { abs(withBeat[it] - base[it]) > 100 })
        }
        assertArrayEquals(Deck().feed(17000, 1000), deck.feed(17000, 1000))
        assertTrue(deck.proc.idleBeatRendered)
        assertTrue(deck.proc.canBypass())
        assertTrue(deck.proc.layerTelemetry().beat.rms > .01f)
    }

    @Test fun unknownMeterUsesMeasuredPulsesAtNonIntegerPeriod() {
        val deck = Deck(44100)
        assertTrue(deck.proc.scheduleIdleBeat(2, 0.0, 437.3, 11, "latin"))
        assertNotEquals(Deck(44100).feed(0, 4800).contentHashCode(), deck.feed(0, 4800).contentHashCode())
        assertFalse(deck.proc.canBypass())
        deck.feed(4800, 50)
        assertTrue(deck.proc.canBypass())
        assertTrue(deck.proc.idleBeatRendered)
    }

    @Test fun recipeFamiliesProduceDistinctRealPcm() {
        val hashes = listOf("club", "latin", "chill", "build").map {
            val deck = Deck()
            assertTrue(deck.proc.scheduleIdleBeat(3, 0.0, 500.0, 32, it))
            deck.feed(0, 2000).contentHashCode()
        }
        assertEquals(4, hashes.toSet().size)
    }

    @Test fun knownVoiceCanKeepSubtleBeatRatherThanSwooshOnly() {
        val full = Deck()
        val light = Deck()
        for ((d, safe) in listOf(full to false, light to true)) {
            assertTrue(d.proc.scheduleIdleBeat(1, 0.0, 500.0, 32, "club", .7f, safe))
            d.feed(0, 2000)
        }
        val quiet = light.proc.layerTelemetry().beat.rms
        assertTrue(quiet > .003f)
        assertTrue(quiet < full.proc.layerTelemetry().beat.rms * .6f)
    }

    @Test fun noIdleLayerLeavesOriginalPcmBitExact() {
        val deck = Deck(48000, 2)
        assertTrue(deck.proc.canBypass())
        assertArrayEquals(Deck(48000, 2).feed(0, 250), deck.feed(0, 250))
        assertEquals(0, deck.proc.layerTelemetry().beat.samples.toInt())
    }

    @Test fun armTakesOwnershipAndSeeksCancelIdleBeat() {
        val deck = Deck()
        deck.proc.scheduleIdleBeat(1, 0.0, 500.0, 32)
        deck.feed(0, 100)
        deck.proc.arm(script)
        assertFalse(deck.proc.idleBeatActive)
        deck.proc.clear()
        deck.proc.scheduleIdleBeat(2, 100.0, 500.0, 32)
        deck.feed(100, 100)
        deck.proc.flush()
        assertFalse(deck.proc.idleBeatActive)
        assertArrayEquals(Deck().feed(3000, 100), deck.feed(3000, 100))
    }

    @Test fun customNonGridDropsContributeWithoutClaimingGrid() {
        // A confirmed grid is unnecessary for a custom one-shot; it is still
        // required for a synchronized BeatPlayer phrase.
        for (id in listOf("dj_1", "dj_6")) {
            val deck = Deck()
            deck.proc.arm(script.copy(beatMatched = false, vocalSafe = true,
                voicePresence = "unknown", dropPresetId = id))
            deck.feed(2000, 800)
            assertEquals(id, deck.proc.renderedDropId)
            assertFalse(deck.proc.renderedBeatPlayer)
        }
    }

    @Test fun knownVoiceBlocksStrongDropEvenWithConfidentPulse() {
        val deck = Deck()
        deck.proc.arm(script.copy(voicePresence = "present"))
        deck.feed(0, 3000)
        assertNull(deck.proc.renderedDropId)
        assertEquals(0f, deck.proc.layerTelemetry().drop.rms, 0f)
    }

    @Test fun everyPreviewHasBoundedDistinctRealPcmAt44100Stereo() {
        val deck = Deck(44100, 2)
        val hashes = mutableSetOf<Int>()
        var elapsedMs = 0
        for ((i, preset) in CrossmixDjDrops.bank.withIndex()) {
            assertTrue("Preview must arm: ${preset.id}", deck.proc.schedulePreview(i.toLong(), preset.id, 1f))
            // The longest custom one-shot is 3.565 s. Render each entire file
            // plus a release margin before arming the next one.
            val pcm = deck.feed(elapsedMs, 4000, 0)
            elapsedMs += 4000
            hashes += pcm.contentHashCode()
            assertEquals(preset.id, deck.proc.renderedDropId)
            assertTrue("Audible PCM: ${preset.id}", deck.proc.layerTelemetry().drop.rms > .005f)
            assertTrue(deck.proc.layerTelemetry().master.peak <= 1f)
            assertTrue("Preview must finish: ${preset.id}", deck.proc.canBypass())
            assertTrue(pcm.indices.step(2).all { pcm[it] == pcm[it + 1] })
        }
        assertEquals((1..11).map { "dj_$it" }.toSet(), CrossmixDjDrops.bank.map { it.id }.toSet())
        assertEquals(11, hashes.size)
    }

    @Test fun previewDoesNotConsumeOpeningTokenAndMuteRejectsPreview() {
        val deck = Deck()
        deck.proc.setOutputGain(0f)
        assertFalse(deck.proc.schedulePreview(1, "dj_1"))
        assertFalse(deck.proc.scheduleOpening(1))
        deck.proc.setOutputGain(1f)
        assertTrue(deck.proc.schedulePreview(1, "dj_1"))
        deck.feed(0, 1200)
        assertTrue(deck.proc.scheduleOpening(1))
        deck.feed(1200, 1200)
        assertFalse(deck.proc.scheduleOpening(1))
    }

    @Test fun postMasterGainScalesMeterButNotPcmAndMutedHasNoEvidence() {
        val loud = Deck()
        val low = Deck()
        loud.proc.schedulePreview(1, "dj_1")
        low.proc.schedulePreview(1, "dj_1")
        low.proc.setOutputGain(.25f)
        assertArrayEquals(loud.feed(0, 800), low.feed(0, 800))
        assertEquals(loud.proc.dropRms * .25f, low.proc.dropRms, .00001f)
        val muted = Deck()
        muted.proc.schedulePreview(1, "dj_1")
        muted.proc.setOutputGain(0f)
        assertArrayEquals(Deck().feed(0, 800), muted.feed(0, 800))
        assertNull(muted.proc.renderedDropId)
    }

    @Test fun idleMeterIsSameFrameContributionAndMasterMatchesPcm() {
        val deck = Deck(48000)
        deck.proc.scheduleIdleBeat(1, 0.0, 500.0, 32, "club")
        val pcm = deck.feed(0, 2000)
        val base = Deck(48000).feed(0, 2000)
        val delta = IntArray(pcm.size) { pcm[it] - base[it] }
        val meter = deck.proc.layerTelemetry()
        assertEquals(rms(delta) / 32768.0, meter.beat.rms.toDouble(), .0001)
        assertEquals(rms(pcm) / 32768.0, meter.master.rms.toDouble(), .0001)
        assertTrue(meter.beat.rms / meter.dry.rms in .12f..0.55f)
        assertEquals(0f, meter.drop.rms, 0f)
    }

    @Test fun jointHighPeakIdleLayersDoNotClipOrMutateUnownedDeck() {
        val active = Deck(48000, 2)
        val other = Deck(48000, 2)
        active.proc.scheduleIdleBeat(3, 0.0, 500.0, 32, "club", 1f, intensity = 1.5f)
        assertTrue(active.proc.schedulePreview(7, "dj_6", 1.5f))
        val pcm = active.feed(0, 1200, 30000)
        assertTrue(pcm.all { it in -32768..32767 })
        assertTrue(active.proc.layerTelemetry().master.peak <= 1f)
        assertArrayEquals(Deck(48000, 2).feed(0, 1200, 30000), other.feed(0, 1200, 30000))
    }

    @Test fun cancelledPreviewImmediatelyReturnsDryPcm() {
        val deck = Deck()
        assertTrue(deck.proc.schedulePreview(1, "dj_6"))
        val rendered = deck.feed(0, 200)
        val dry = Deck().feed(0, 200)
        assertTrue("Preview must already alter the dry PCM",
            rms(IntArray(rendered.size) { rendered[it] - dry[it] }) > 100)
        assertTrue(deck.proc.openingActive)
        deck.proc.cancelOpening()
        assertTrue(deck.proc.canBypass())
        assertArrayEquals(Deck().feed(200, 400), deck.feed(200, 400))
    }
}
