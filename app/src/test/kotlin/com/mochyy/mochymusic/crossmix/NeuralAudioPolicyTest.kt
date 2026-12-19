package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.sin

class NeuralAudioPolicyTest {
    @Test fun moderateAndSevereHeatAlwaysDisableInference() {
        for (thermal in 2..6) for (profile in 0..3)
            assertFalse(NeuralThermalPolicy.evaluate(thermal, false, profile).allowed)
    }

    @Test fun systemBatterySaverOverridesPerformance() {
        for (profile in 0..3) assertFalse(NeuralThermalPolicy.evaluate(0, true, profile).allowed)
    }

    @Test fun lightHeatLimitsWindowAndThreads() {
        val budget = NeuralThermalPolicy.evaluate(1, false, 2)
        assertEquals(1, budget.threads)
        assertEquals(12, budget.windowSeconds)
        assertFalse(budget.tail)
    }

    @Test fun coolPerformanceAndAutomaticHaveBoundedBudgets() {
        val fast = NeuralThermalPolicy.evaluate(0, false, 2)
        val auto = NeuralThermalPolicy.evaluate(0, false, 3)
        assertEquals(2, fast.threads)
        assertEquals(1, auto.threads)
        assertEquals(18, fast.windowSeconds)
        assertTrue(fast.tail && auto.tail)
    }

    @Test fun pcmCaptureDoesNotMoveSourceAndOnlyMarksCompleteTail() {
        val rate = 22050
        val source = ShortBuffer.wrap(ShortArray(rate * 17) { if (it < rate * 8) 11 else 23 })
        val capture = NeuralPcmCapture(8, true)
        capture.consume(source, 1, rate)
        assertEquals(0, source.position())
        assertEquals(1, capture.windows(false).size)
        val windows = capture.windows(true)
        assertEquals(2, windows.size)
        assertEquals(9000L, windows[1].startMs)
        assertEquals(11, windows[0].stereo[0].toInt())
        assertEquals(23, windows[1].stereo.last().toInt())
    }

    @Test fun melFrontendHasFiniteFeaturesForSilenceAndTone() {
        val n = 22050
        val silence = NeuralSpectrum.mel(FloatArray(n)) { true }!!
        val tone = NeuralSpectrum.mel(FloatArray(n) { sin(2 * PI * 440 * it / n).toFloat() }) { true }!!
        assertEquals(silence.frames * 128, silence.data.size)
        assertEquals(silence.data.size, tone.data.size)
        assertTrue(silence.data.all { it.isFinite() && it in 0f..1e-6f })
        assertTrue(tone.data.all { it.isFinite() && it >= 0f })
        assertTrue(tone.data.any { it > 0f })
    }

    @Test fun regularBeatLogitsRecoverBpmAndDownbeats() {
        val beat = FloatArray(300) { -5f }
        val down = FloatArray(300) { -5f }
        for (i in 0 until 300 step 25) beat[i] = 4f
        for (i in 0 until 300 step 100) down[i] = 4f
        val result = NeuralInference.grid(beat, down, 1000L)!!
        assertEquals(120f, result.bpm, 0.01f)
        assertEquals(1000L, result.beats.first())
        assertEquals(listOf(1000L, 3000L, 5000L), result.downbeats.toList())
        assertTrue(result.confidence > 0.9f)
    }

    @Test fun vocalEvidenceNeverTreatsUnknownAsSilence() {
        val evidence = NeuralEvidence(false, listOf(NeuralSegment(
            0, 3000, longArrayOf(), longArrayOf(), 0f, 0f, floatArrayOf(0.08f, 0.7f, -1f))))
        assertEquals(true, evidence.quiet(100, 900))
        assertEquals(false, evidence.quiet(900, 1500))
        assertNull(evidence.quiet(1900, 2200))
        assertNull(evidence.quiet(3100, 4000))
    }
}
