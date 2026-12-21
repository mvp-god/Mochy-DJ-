package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.sin

class NeuralAudioPolicyTest {
    @Test fun neuralJobCausesSeparatePolicyNoEvidenceAndWorkerFailures() {
        assertEquals(NeuralJobStatus.SKIPPED, NeuralJobCause.POLICY.status)
        assertEquals(NeuralJobStatus.SKIPPED, NeuralJobCause.NO_EVIDENCE.status)
        assertEquals(NeuralJobStatus.CANCELLED, NeuralJobCause.CANCELLED.status)
        assertEquals(NeuralJobStatus.READY, NeuralJobCause.PARTIAL_MODEL_ERROR.status)
        for (cause in listOf(NeuralJobCause.MODEL_ERROR, NeuralJobCause.BIND_FAILED,
            NeuralJobCause.SEND_FAILED, NeuralJobCause.DISCONNECTED, NeuralJobCause.BINDING_DIED,
            NeuralJobCause.NULL_BINDING, NeuralJobCause.TIMEOUT, NeuralJobCause.BAD_RESPONSE,
            NeuralJobCause.MODEL_UNAVAILABLE, NeuralJobCause.WORKER_ERROR)) {
            assertEquals(NeuralJobStatus.FAILED, cause.status)
        }
    }

    @Test fun workerReplyAcceptsOnlyWorkerTerminalCauses() {
        for (cause in NeuralJobCause.entries) {
            assertEquals(if (cause.workerReply) cause else NeuralJobCause.BAD_RESPONSE,
                NeuralJobCause.decodeWorker(cause.ordinal))
        }
        assertEquals(NeuralJobCause.BAD_RESPONSE, NeuralJobCause.decodeWorker(-1))
        assertEquals(NeuralJobCause.BAD_RESPONSE, NeuralJobCause.decodeWorker(Int.MAX_VALUE))
    }

    @Test fun processExitMarkerIsBoundedAndRejectsUnknownData() {
        for (stage in NeuralProgress.entries) {
            val marker = NeuralExitMarker.encode(stage)
            assertEquals(4, marker.size)
            assertEquals(stage, NeuralExitMarker.decode(marker))
        }
        assertNull(NeuralExitMarker.decode(null))
        assertNull(NeuralExitMarker.decode("private information".toByteArray()))
        val marker = NeuralExitMarker.encode(NeuralProgress.BEAT_INFERENCE)
        marker[3] = -1
        assertNull(NeuralExitMarker.decode(marker))
    }

    @Test fun historicalExitCorrelationRequiresMatchingPidAndCurrentJobWindow() {
        val job = NeuralDiagnosticSnapshot(workerPid = 23, startedAtMillis = 1_000L,
            finishedAtMillis = 2_000L)
        assertTrue(NeuralExitMarker.matches(23, 1_500L, job))
        assertFalse(NeuralExitMarker.matches(24, 1_500L, job))
        assertFalse(NeuralExitMarker.matches(23, 999L, job))
        assertFalse(NeuralExitMarker.matches(23, 4_001L, job))
        assertFalse(NeuralExitMarker.matches(23, 1_500L, job.copy(finishedAtMillis = null)))
        assertEquals(500L, NeuralExitMarker.age(2_000L, 1_500L))
        assertNull(NeuralExitMarker.age(2_000L, 2_001L))
        assertNull(NeuralExitMarker.age(2_000L, 0L))
    }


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
        assertFalse(gate.allows(37000, 0, false, true))
        assertTrue(gate.allows(56999, 0, false, true))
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

    @Test fun coolingStartsAtFirstObservedCoolSampleNotFirstHotSample() {
        val gate = NeuralRecoveryGate()
        assertFalse(gate.allows(0, 3, false, true))
        assertFalse(gate.allows(120_000, 0, false, true))
        assertFalse(gate.allows(139_999, 0, false, true))
        assertTrue(gate.allows(140_000, 0, false, true))
    }

    @Test fun captureStopsWhenThermalBudgetShrinks() {
        val capture = NeuralPcmCapture(12, true)
        assertTrue(capture.fits(NeuralThermalPolicy.evaluate(0, false, 2)))
        assertFalse(capture.fits(NeuralThermalPolicy.evaluate(1, false, 2)))
        capture.discard()
        assertTrue(capture.windows(true).isEmpty())
    }

    @Test fun aCompleteNativeDecodeIsNotCompleteNeuralEvidenceWithOnlyAHead() {
        val rate = 22050
        val capture = NeuralPcmCapture(8, false)
        repeat(3) { capture.consume(ShortBuffer.wrap(ShortArray(rate * 4 * 2)), 2, rate) }
        assertEquals(1, capture.windows(true).size)
        assertFalse(capture.completeEvidence(true))
        val short = NeuralPcmCapture(8, false)
        short.consume(ShortBuffer.wrap(ShortArray(rate * 8)), 1, rate)
        assertTrue(short.completeEvidence(true))
        assertFalse(short.completeEvidence(false))
    }

    @Test fun stereoBulkCapturePreservesExactFramesAcrossWrapAndChunkBoundaries() {
        val rate = 22050
        val size = rate * 11
        val values = ShortArray(size * 2) { i -> (i % 32749).toShort() }
        val capture = NeuralPcmCapture(8, true)
        val source = ShortBuffer.wrap(values)
        val split = rate * 3 * 2
        source.limit(split)
        capture.consume(source, 2, rate)
        assertEquals(0, source.position())
        source.limit(values.size)
        source.position(split)
        capture.consume(source, 2, rate)
        assertEquals(split, source.position())
        val windows = capture.windows(true)
        assertEquals(2, windows.size)
        assertEquals(3000L, windows.last().startMs)
        assertArrayEquals(values.copyOf(rate * 8 * 2), windows.first().stereo)
        assertArrayEquals(values.copyOfRange(rate * 3 * 2, values.size), windows.last().stereo)
        assertTrue(capture.completeEvidence(true))
    }

    @Test fun legacySingleSegmentCompletionIsNotMistakenForKnownTail() {
        val file = java.io.File.createTempFile("neural-legacy", ".bin")
        try {
            val evidence = NeuralEvidence(true, listOf(NeuralSegment(0, 8000,
                longArrayOf(0, 500), longArrayOf(0), 120f, 0.9f, floatArrayOf(0.1f))))
            NeuralWire.writeEvidence(file, evidence)
            assertTrue(NeuralWire.readEvidence(file)!!.complete)
            java.io.RandomAccessFile(file, "rw").use { it.writeInt(1) }
            val legacy = NeuralWire.readEvidence(file)!!
            assertFalse(legacy.complete)
            assertArrayEquals(evidence.segments.single().beats, legacy.segments.single().beats)
        } finally { file.delete() }
    }

    @Test fun workerBudgetReflectsActualWindowsInsteadOfProfileMaximum() {
        val rate = 22050
        val head = NeuralPcmCapture.Window(0, rate, ShortArray(rate * 8 * 2))
        val tail = head.copy(startMs = 12000)
        val request = NeuralThermalPolicy.requestFor(listOf(head))!!
        val light = NeuralThermalPolicy.evaluate(1, false, 2)
        assertTrue(light.covers(request))
        assertFalse(light.covers(NeuralThermalPolicy.requestFor(listOf(head, tail))!!))
    }

    @Test fun resamplingStopsOnCancellationAtEqualAndUnequalRates() {
        val window = NeuralPcmCapture.Window(0, 44100, ShortArray(44100 * 2))
        for (rate in listOf(44100, 22050)) {
            var checks = 0
            assertNull(NeuralSpectrum.resample(window, rate, -1) { ++checks < 3 })
            assertEquals(3, checks)
        }
    }

    @Test fun cachedPolyphaseKernelsPreserveConstantInputAndChannelSeparation() {
        val window = NeuralPcmCapture.Window(0, 48000, ShortArray(4800) { if (it % 2 == 0) 8192 else -8192 })
        val left = NeuralSpectrum.resample(window, 44100, 0) { true }!!
        val right = NeuralSpectrum.resample(window, 44100, 1) { true }!!
        val mono = NeuralSpectrum.resample(window, 44100, -1) { true }!!
        assertTrue(left.all { kotlin.math.abs(it - 0.25f) < 1e-5f })
        assertTrue(right.all { kotlin.math.abs(it + 0.25f) < 1e-5f })
        assertTrue(mono.all { it == 0f })
        assertArrayEquals(left, NeuralSpectrum.resample(window, 44100, 0) { true }!!, 0f)
    }

    @Test fun vocalWorkspaceReusesInputAndClearsPaddingBeforeShorterWindow() {
        val workspace = NeuralSpectrum.VocalWorkspace()
        val first = workspace.prepare(300)
        val stride = NeuralSpectrum.VocalFrames
        first.put(299, 0.9f)
        first.put(stride * 2 + 299, 0.7f)
        val second = workspace.prepare(200)
        assertSame(first, second)
        assertEquals(0f, second.get(299), 0f)
        assertEquals(0f, second.get(stride * 2 + 299), 0f)
        assertEquals(0, second.position())
    }

    @Test fun polyphaseFrontendMatchesOriginalReferenceIncludingReflectedBoundaries() {
        val source = ShortArray(200) { ((it * 7919) % 65536 - 32768).toShort() }
        val window = NeuralPcmCapture.Window(0, 48000, source)
        val rate = 22050
        val expected = FloatArray((window.frames.toLong() * rate / window.rate).toInt())
        val step = window.rate.toDouble() / rate
        val cutoff = rate.toDouble() / window.rate * 0.94
        for (index in expected.indices) {
            val pos = index * step
            val center = kotlin.math.floor(pos).toInt()
            val phase = ((pos - center) * 128).toInt().coerceIn(0, 127)
            val weights = FloatArray(24) { tap ->
                val x = (tap - 11) - phase.toDouble() / 128
                val sinc = if (kotlin.math.abs(x) < 1e-8) cutoff else sin(PI * cutoff * x) / (PI * x)
                (sinc * (0.5 + 0.5 * kotlin.math.cos(PI * x / 12))).toFloat()
            }
            val sum = weights.sum().takeIf { kotlin.math.abs(it) > 1e-6f } ?: 1f
            var result = 0f
            for (tap in weights.indices) {
                val frame = center + tap - 11
                val period = (window.frames - 1) * 2
                val mapped = ((frame % period) + period) % period
                val reflected = if (mapped < window.frames) mapped else period - mapped
                val mono = (source[reflected * 2].toInt() + source[reflected * 2 + 1].toInt()) / 65536f
                result += mono * (weights[tap] / sum)
            }
            expected[index] = result.coerceIn(-1f, 1f)
        }
        assertArrayEquals(expected, NeuralSpectrum.resample(window, rate, -1) { true }!!, 0f)
    }

    @Test fun overlappingVocalEvidenceUsesObservedPeakAndSkipsUnknownBins() {
        val head = NeuralSegment(0, 3000, longArrayOf(), longArrayOf(), 0f, 0f,
            floatArrayOf(0.1f, -1f, 0.1f))
        val tail = NeuralSegment(1000, 4000, longArrayOf(), longArrayOf(), 0f, 0f,
            floatArrayOf(0.7f, 0.8f, -1f))
        val evidence = NeuralEvidence(true, listOf(head, tail))
        assertEquals(0.7f, evidence.vocalAt(1500)!!, 0f)
        assertEquals(0.8f, evidence.vocalAt(2500)!!, 0f)
        assertNull(evidence.vocalAt(3500))
        assertEquals(false, evidence.quiet(1000, 2900))
    }
}
