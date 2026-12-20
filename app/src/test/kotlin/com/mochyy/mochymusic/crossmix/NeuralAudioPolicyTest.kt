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
        assertEquals(8, budget.windowSeconds)
        assertFalse(budget.tail)
    }

    @Test fun coolPerformanceAndAutomaticHaveBoundedBudgets() {
        val fast = NeuralThermalPolicy.evaluate(0, false, 2)
        val auto = NeuralThermalPolicy.evaluate(0, false, 3)
        assertEquals(1, fast.threads)
        assertEquals(1, auto.threads)
        assertEquals(12, fast.windowSeconds)
        assertEquals(10, auto.windowSeconds)
        assertTrue(fast.tail)
        assertFalse(auto.tail)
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

    @Test fun memoryReserveProtectsPlayerEvenBeforeSystemLowMemory() {
        val mib = 1024L * 1024L
        assertFalse(NeuralThermalPolicy.memoryAllows(900 * mib, 200 * mib, false, false))
        assertFalse(NeuralThermalPolicy.memoryAllows(1500 * mib, 900 * mib, false, false))
        assertTrue(NeuralThermalPolicy.memoryAllows(1800 * mib, 400 * mib, false, false))
    }

    @Test fun lowMemoryAndLowRamDeviceDisableOptionalWork() {
        val mib = 1024L * 1024L
        assertFalse(NeuralThermalPolicy.memoryAllows(3000*mib, 100*mib, true, false))
        assertFalse(NeuralThermalPolicy.memoryAllows(3000*mib, 100*mib, false, true))
        assertFalse(NeuralThermalPolicy.evaluate(0, false, 2, memorySafe = false).allowed)
    }

    @Test fun voiceAndSettingsOverridePerformance() {
        for (profile in 0..3) {
            assertFalse(NeuralThermalPolicy.evaluate(0, false, profile, speechBusy = true).allowed)
            assertFalse(NeuralThermalPolicy.evaluate(0, false, profile, settingsOpen = true).allowed)
        }
    }

    @Test fun fileProtocolRejectsOversizedOrMalformedPcm() {
        assertFalse(NeuralWire.validWindow(0, 96000, Int.MAX_VALUE, 12))
        assertFalse(NeuralWire.validWindow(-1, 44100, 44000, 12))
        assertFalse(NeuralWire.validWindow(0, 44100, 44101, 12))
        assertFalse(NeuralWire.validWindow(0, 384000, 44000, 12))
        assertTrue(NeuralWire.validWindow(0, 44100, 88200, 12))
    }

    @Test fun pcmRequestRoundTripAndRejectsTrailingData() {
        val file = java.io.File.createTempFile("neural-test", ".bin")
        try {
            val window = NeuralPcmCapture.Window(800L, 22050, shortArrayOf(1,2,3,4))
            val budget = NeuralThermalPolicy.evaluate(0, false, 3)
            NeuralWire.writeRequest(file, NeuralWire.Work(listOf(window), false, budget))
            val decoded = NeuralWire.readRequest(file)
            assertEquals(budget, decoded.budget)
            assertEquals(800L, decoded.windows.single().startMs)
            assertArrayEquals(window.stereo, decoded.windows.single().stereo)
            file.appendBytes(byteArrayOf(1))
            assertTrue(runCatching { NeuralWire.readRequest(file) }.isFailure)
        } finally { file.delete() }
    }

    @Test fun resultProtocolRoundTripAndRejectsCorruption() {
        val file = java.io.File.createTempFile("neural-evidence", ".bin")
        try {
            val evidence = NeuralEvidence(false, listOf(NeuralSegment(0, 2000,
                longArrayOf(0, 500), longArrayOf(0), 120f, 0.9f, floatArrayOf(0.1f, 0.7f))))
            NeuralWire.writeEvidence(file, evidence)
            val decoded = NeuralWire.readEvidence(file)!!
            assertArrayEquals(longArrayOf(0,500), decoded.segments.single().beats)
            assertEquals(false, decoded.quiet(900, 1500))
            file.writeBytes(byteArrayOf(0))
            assertNull(NeuralWire.readEvidence(file))
        } finally { file.delete() }
    }
    @Test fun cooldownRequiresSustainedRecoveryAfterPressure() {
        val gate = NeuralRecoveryGate()
        assertTrue(gate.allows(0, 0, false, true))
        assertFalse(gate.allows(1000, 2, false, true))
        assertFalse(gate.allows(15000, 0, false, true))
        assertFalse(gate.allows(17000, 0, true, true))
        assertFalse(gate.allows(36999, 0, false, true))
        assertTrue(gate.allows(37000, 0, false, true))
    }

    @Test fun budgetCannotContinueHeavyInferenceAfterThermalDowngrade() {
        val hot = NeuralThermalPolicy.evaluate(1, false, 2)
        val original = NeuralThermalPolicy.evaluate(0, false, 2)
        assertFalse(hot.covers(original))
        assertTrue(original.covers(hot))
        assertFalse(NeuralThermalPolicy.evaluate(2, false, 2).covers(hot))
    }

    @Test fun automaticAndSaverDoNotDecodeCachedAudioAgainForNeuralEnrichment() {
        assertFalse(NeuralThermalPolicy.cachedEnrichmentAllowed(0))
        assertFalse(NeuralThermalPolicy.cachedEnrichmentAllowed(1))
        assertTrue(NeuralThermalPolicy.cachedEnrichmentAllowed(2))
        assertFalse(NeuralThermalPolicy.cachedEnrichmentAllowed(3))
    }
}
