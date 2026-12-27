package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Suppress("DEPRECATION")
class CrossmixBeatPlayerAndBalanceTest {
    @get:org.junit.Rule val customBank: org.junit.rules.TestRule = QoreCustomBankFixture()

    @Test fun beatPlayerSynthesizesNonZeroBuildAndCleanSettleAcross44100And48000() {
        for (rate in listOf(44_100, 48_000)) {
            val out = requireNotNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.DrumRollRelease, rate, 500.0, energy = 0.75f))
            val inc = requireNotNull(CrossmixBeatPlayer.prepare(CrossmixRole.Incoming, CrossmixStyle.DrumRollRelease, rate, 500.0, energy = 0.75f))
            val beat = rate / 2
            assertTrue((-beat until 0).any { abs(out.sample(it, 0.35f)) > 0.005f })
            // Zero double-hit at swap frame 0: outgoing stops before 0, incoming starts at 0.
            assertEquals(0f, out.sample(0, 0.35f), 0f)
            assertTrue((0 until beat).any { abs(inc.sample(it, 0.35f)) > 0.005f })
            assertEquals(0f, inc.sample(-1, 0.35f), 0f)
        }
    }

    @Test fun beatPlayerStaysBoundedAndAdaptsToVocalSafeMode() {
        val vocalSafe = requireNotNull(CrossmixBeatPlayer.prepare(CrossmixRole.Outgoing, CrossmixStyle.ClubSweep, 48_000, 500.0, energy = 0.30f, vocalSafe = true))
        val beat = 24_000
        val peak = (-4 * beat until 0 step 16).maxOf { abs(vocalSafe.sample(it, 0.30f)) }
        assertTrue(peak in 0.0001f..0.40f)
    }

    @Test fun djDropsBankHas11UserPresetsRotatesAndRespectsSpacing() {
        assertEquals(11, CrossmixDjDrops.bank.size)
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(energyDelta = 0f, transitionsSinceLastDrop = 1, vocalActive = false, clockSpeechActive = false, isSessionOpening = false))
        assertTrue(CrossmixDjDrops.shouldTriggerContextual(energyDelta = 0f, transitionsSinceLastDrop = 3, vocalActive = false, clockSpeechActive = false, isSessionOpening = false))
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(energyDelta = 0f, transitionsSinceLastDrop = 5, vocalActive = true, clockSpeechActive = false, isSessionOpening = false))
        assertFalse(CrossmixDjDrops.shouldTriggerContextual(energyDelta = 0f, transitionsSinceLastDrop = 5, vocalActive = false, clockSpeechActive = true, isSessionOpening = true))
        assertTrue(CrossmixDjDrops.shouldTriggerContextual(energyDelta = 0f, transitionsSinceLastDrop = 0, vocalActive = false, clockSpeechActive = false, isSessionOpening = true))

        val first = CrossmixDjDrops.selectWeightedPreset(null, emptyList(), .8f, false)
        val second = CrossmixDjDrops.selectWeightedPreset(null, listOf(first.id), .8f, false)
        assertNotEquals(first.id, second.id)
        val pcm = CrossmixDjDrops.loadPcm(first, 48_000)
        assertTrue(pcm.isNotEmpty() && pcm.any { abs(it) > 0.02f } && pcm.all { it.isFinite() && abs(it) <= 0.6f })
    }

    @Test fun masterBalancePreservesWetTailWhenDryFaderDropsToZero() {
        val combined = CrossmixMasterBalance.combineLayers(
            dry = 0.80f,
            wet = 0.32f,
            percussion = 0.12f,
            dryGain = 0f,
            dryTaper = 0f,
            wetTailGain = 1f,
        )
        assertEquals(0.44f, combined, 0.001f)
    }

    @Test fun masterBalanceLimitsCorrelatedPeaksBelowCeiling() {
        val gain = CrossmixMasterBalance.coordinatedDuckGain(selfPeak = 0.85f, partnerPeak = 0.85f)
        assertTrue(gain < 0.70f)
        assertTrue((0.85f + 0.85f) * gain <= 1.05f)
        assertEquals(1f, CrossmixMasterBalance.coordinatedDuckGain(selfPeak = 0.30f, partnerPeak = 0.30f), 0.001f)
    }

    @Test fun processorWetEchoSurvivesAfterDryFadeInSignatureEchoDrop() {
        val rate = 16_000
        val beat = rate / 2
        val proc = CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            flush()
            arm(CrossmixTransitionAudioProcessor.Script(
                CrossmixRole.Outgoing, CrossmixStyle.SignatureEchoDrop, 0,
                8f, 0.0, 500.0, 500.0, 10f, 0.0, 0L, swapBeat = 4f,
            ))
        }
        val pcm = ByteBuffer.allocateDirect(256 * 2 * 2).order(ByteOrder.nativeOrder())
        var lateTailEnergy = 0L
        for (start in 0 until 8 * beat step 256) {
            pcm.clear()
            repeat(256) { i ->
                val v = (18_000 * sin(2 * PI * (start + i) * 320 / rate)).toInt().toShort()
                pcm.putShort(v); pcm.putShort(v)
            }
            pcm.rewind()
            proc.onInputTimestamp(start * 1_000_000L / rate)
            proc.queueInput(pcm)
            val out = proc.output
            if (start >= 6 * beat) {
                while (out.hasRemaining()) lateTailEnergy += abs(out.getShort().toInt())
            }
        }
        assertTrue("Expected audible wet echo/BeatPlayer tail after swap", lateTailEnergy > 10_000L)
        assertTrue(proc.renderedEffect)
        assertNotNull(proc.firstEffectBeat)
    }
}
