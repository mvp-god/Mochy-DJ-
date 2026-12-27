package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.NativeAnalysisPolicy
import com.mochyy.mochymusic.crossmix.QoreDjEventStatus
import com.mochyy.mochymusic.crossmix.QoreDjMixerSettings
import com.mochyy.mochymusic.crossmix.QoreDjPreviewMode
import com.mochyy.mochymusic.ui.component.DjQoreMonitorSnapshot
import com.mochyy.mochymusic.ui.component.reasonText
import com.mochyy.mochymusic.ui.component.relativeDbText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.5.5 causal end-to-end PCM, dynamic bus mixer, preview lifecycle, hot-slider,
 * wet-tail continuity, and B-deck diagnostics verification.
 */
class QoreDjDynamicMixerAudioTest {
    @get:org.junit.Rule val customBank: org.junit.rules.TestRule = QoreCustomBankFixture()

    private val sampleRate = 48_000
    private val channels = 2

    private fun configuredProcessor(): CrossmixTransitionAudioProcessor =
        CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
            flush()
        }

    private fun sineBlock(frames: Int, amp: Float, freqHz: Double = 220.0, startFrame: Int = 0): ShortArray {
        val out = ShortArray(frames * channels)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * (startFrame + i) / sampleRate) * amp * 32767.0)
                .toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun feed(proc: CrossmixTransitionAudioProcessor, pcm: ShortArray): ShortArray {
        val buf = ByteBuffer.allocateDirect(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) buf.putShort(s)
        buf.flip()
        proc.queueInput(buf)
        val out = proc.getOutput()
        val result = ShortArray(out.remaining() / 2)
        for (i in result.indices) result[i] = out.short
        return result
    }

    private fun rms(pcm: ShortArray): Double {
        if (pcm.isEmpty()) return 0.0
        var sum = 0.0
        for (s in pcm) {
            val v = s / 32768.0
            sum += v * v
        }
        return sqrt(sum / pcm.size)
    }

    private fun diffRms(a: ShortArray, b: ShortArray): Double {
        val n = minOf(a.size, b.size)
        if (n == 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val d = (a[i] - b[i]) / 32768.0
            sum += d * d
        }
        return sqrt(sum / n)
    }

    private fun peak(pcm: ShortArray): Float {
        var max = 0f
        for (s in pcm) {
            val v = abs(s / 32768f)
            if (v > max) max = v
        }
        return max
    }

    @Test
    fun tenTwoDeckPcmTransitionsRetainWetEffectsAndContinuousDryMusic() {
        val styles = listOf(CrossmixStyle.SignatureEchoDrop, CrossmixStyle.ReverbWash,
            CrossmixStyle.FilterSweep, CrossmixStyle.ReverseCymbal, CrossmixStyle.Downlifter)
        val frames = sampleRate / 20
        for (matched in listOf(true, false)) {
            for (style in styles) {
                val decks = CrossmixRole.entries.map { role ->
                    configuredProcessor().apply {
                        dynamicSessionMixer = true
                        mixerSettings = QoreDjMixerSettings(beatTrimDb = 10f, dropTrimDb = 10f)
                        arm(CrossmixTransitionAudioProcessor.Script(
                            role = role, style = style, variation = 0, lengthBeats = 16f,
                            anchorMs = 0.0, mediaPerBeatMs = 250.0, musicalBeatMs = 250.0,
                            endBeat = 24f, calibrationMs = 0.0, calibrationNanos = 0L,
                            yieldAmount = 0f, swapBeat = 8f, energy = 0.75f,
                            performanceMode = true, beatMatched = matched,
                            dropPresetId = "chill_warm_chime".takeIf { role == CrossmixRole.Outgoing },
                        ))
                    }
                }
                for (block in 0 until 80) {
                    val timestamp = block * 50_000L
                    val (a, b) = decks.map { proc ->
                        proc.onInputTimestamp(timestamp)
                        feed(proc, sineBlock(frames, 0.62f, 196.0, block * frames))
                    }
                    var power = 0.0
                    var maxPeak = 0f
                    for (index in a.indices) {
                        val sum = (a[index] + b[index]) / 32_768f
                        maxPeak = maxOf(maxPeak, abs(sum))
                        power += sum * sum
                    }
                    assertTrue("$style matched=$matched at $timestamp µs was silent", sqrt(power / a.size) > .04)
                    assertTrue("$style matched=$matched at $timestamp µs peaked at $maxPeak", maxPeak < .92f)
                }
                assertTrue("$style matched=$matched did not deliver wet PCM",
                    decks.any { it.layerTelemetry().wet.peak > .002f })
                assertTrue("$style matched=$matched did not deliver the drop",
                    decks.first().layerTelemetry().drop.peak > .002f)
                assertEquals(matched, decks.any { it.layerTelemetry().beat.peak > .002f })
            }
        }
    }

    @Test
    fun liveChillBeatSurvivesClockDuckingAndUsesIntensityWithoutDryClipping() {
        fun beatAt(intensity: Float): Float {
            val proc = configuredProcessor().apply {
                dynamicSessionMixer = true
                assertFalse(canBypass())
            }
            val frames = sampleRate / 20
            proc.onInputTimestamp(0L)
            assertTrue(peak(feed(proc, sineBlock(frames, .99f))) <= CrossmixMasterBalance.MasterCeiling)
            assertEquals(50L, proc.nextMediaPositionMs)
            assertTrue(proc.scheduleIdleBeat(1L, 100.0, 500.0, 8, "chill", .3f, true, intensity))
            for (block in 1..82) {
                proc.onInputTimestamp(block * 50_000L)
                proc.setOutputGain(if (block in 16..48) .18f else 1f)
                val output = feed(proc, sineBlock(frames, .5f, 220.0, block * frames))
                assertTrue(peak(output) <= CrossmixMasterBalance.MasterCeiling)
                if (block in 16..48) assertTrue(proc.idleBeatActive)
            }
            assertTrue(proc.idleBeatRendered)
            assertFalse(proc.idleBeatActive)
            return proc.beatBusTelemetry().activeRms
        }
        val soft = beatAt(.4f)
        val full = beatAt(1f)
        assertTrue("Vocal-safe beat rendered too softly at 0 dB ($full)", full > .01f)
        assertTrue("The beat ignored the intensity control ($soft vs $full)", full > soft * 1.35f)
    }

    @Test
    fun mixerSettingsSanitizeClampAndMute() {
        val bad = QoreDjMixerSettings(
            dropTrimDb = Float.NaN,
            beatTrimDb = 42f,
            fxDepth = -5f,
            autoBalance = true,
            dropMuted = false,
            beatMuted = false,
            fxMuted = true,
        ).sanitized()
        assertEquals(0f, bad.dropTrimDb, 1e-4f)
        assertEquals(QoreDjMixerSettings.MaxTrimDb, bad.beatTrimDb, 1e-4f)
        assertEquals(0f, bad.fxDepth, 1e-4f)
        assertEquals(0f, bad.effectiveFxDepth, 1e-4f)

        val boosted = QoreDjMixerSettings(dropTrimDb = 10f, beatTrimDb = -18f, fxDepth = 0.85f).sanitized()
        assertEquals(10f, boosted.dropTrimDb, 1e-4f)
        assertEquals(-18f, boosted.beatTrimDb, 1e-4f)
        assertEquals(0.85f, boosted.effectiveFxDepth, 1e-4f)
    }

    @Test
    fun dynamicBusGainAdaptsWithAutoBalanceAndBoostsAtPlusTenDb() {
        val quietDry = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.05f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 0f, autoBalance = true, muted = false,
        )
        val loudDry = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.35f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 0f, autoBalance = true, muted = false,
        )
        assertTrue("AutoBalance ON should give more gain over loud music ($loudDry > $quietDry)", loudDry > quietDry * 2f)

        val fixedQuiet = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.05f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 0f, autoBalance = false, muted = false,
        )
        val fixedLoud = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.35f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 0f, autoBalance = false, muted = false,
        )
        assertEquals("AutoBalance OFF should use fixed reference", fixedQuiet, fixedLoud, 1e-4f)

        val atZero = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.20f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 0f, autoBalance = true, muted = false,
        )
        val atPlusTen = CrossmixMasterBalance.dynamicBusGain(
            dryRms = 0.20f, sampleActiveRms = 0.24f, targetRelDb = 2.0f, trimDb = 10f, autoBalance = true, muted = false,
        )
        assertTrue("+10 dB trim must increase bus gain ($atPlusTen > $atZero)", atPlusTen > atZero * 2.5f)
        assertEquals(0f, CrossmixMasterBalance.dynamicBusGain(0.2f, 0.24f, 2f, 10f, true, muted = true), 1e-6f)
    }

    @Test
    fun masterLimitAndSoftBusCompressPreventClipping() {
        val extreme = CrossmixMasterBalance.masterLimit(4.5f)
        assertTrue("masterLimit must stay <= 0.99 ($extreme)", extreme in 0.85f..0.99f)
        assertTrue("masterLimit must be symmetric", abs(CrossmixMasterBalance.masterLimit(-4.5f) + extreme) < 1e-5f)
        val compressed = CrossmixMasterBalance.softBusCompress(3.0f)
        assertTrue("softBusCompress must tame hot transients ($compressed)", compressed in 0.70f..0.95f)
    }

    @Test
    fun activeWindowRmsIgnoresLongTrailingSilence() {
        val active = FloatArray(1000) { 0.25f }
        val padded = FloatArray(10_000) { if (it < 1000) 0.25f else 0f }
        val rActive = CrossmixMasterBalance.activeWindowRms(active)
        val rPadded = CrossmixMasterBalance.activeWindowRms(padded)
        assertEquals(rActive, rPadded, 0.01f)
    }

    @Test
    fun allBankDropsNormalizedWithConsistentActiveRmsAndSafePeak() {
        for (preset in CrossmixDjDrops.bank) {
            val samples = CrossmixDjDrops.loadPcm(preset, sampleRate)
            assertTrue("Drop ${preset.id} must synthesize non-empty PCM", samples.isNotEmpty())
            val activeRms = CrossmixMasterBalance.activeWindowRms(samples)
            assertTrue("Drop ${preset.id} activeRms=$activeRms should be >= 0.09", activeRms >= 0.09f)
            assertTrue("Drop ${preset.id} activeRms=$activeRms should be <= 0.35", activeRms <= 0.35f)
            val p = samples.maxOf { abs(it) }
            assertTrue("Drop ${preset.id} peak=$p must be <= 0.60", p <= 0.60f)
        }
    }

    @Test
    fun dropPreviewSoloDucksDryAndRecoversAfterClip() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings.Default
        val dryIn = sineBlock(2048, amp = 0.40f)
        val baselineOut = feed(proc, dryIn)
        val baselineRms = rms(baselineOut)

        assertTrue(proc.schedulePreview(1L, "dj_6", mode = QoreDjPreviewMode.SOLO))
        assertEquals(QoreDjEventStatus.ARMED, proc.previewBusTelemetry().status)
        assertFalse("Processor must NOT bypass while preview is armed", proc.canBypass())

        var maxPeak = 0f
        var diffSum = 0.0
        for (b in 0 until 12) {
            val dry = sineBlock(2048, amp = 0.40f, startFrame = b * 2048)
            val out = feed(proc, dry)
            maxPeak = maxOf(maxPeak, peak(out))
            diffSum += diffRms(out, dry)
        }
        assertTrue("SOLO preview must strongly alter PCM (diffSum=$diffSum)", diffSum / 12.0 > 0.10)
        assertTrue("Master peak must stay <= 1.0 ($maxPeak)", maxPeak <= 1.0f)

        for (b in 12 until 70) {
            feed(proc, sineBlock(2048, amp = 0.40f, startFrame = b * 2048))
        }
        val tele = proc.previewBusTelemetry()
        assertEquals(QoreDjEventStatus.DELIVERED_ESTIMATE, tele.status)
        assertTrue("Preview bus activeRms should be > 0.05 (${tele.activeRms})", (tele.activeRms ?: 0f) > 0.05f)

        val afterOut = feed(proc, sineBlock(2048, amp = 0.40f, startFrame = 70 * 2048))
        val afterRms = rms(afterOut)
        assertTrue("Dry RMS must recover after SOLO preview ($afterRms vs $baselineRms)", abs(afterRms - baselineRms) < 0.03)
        assertTrue("Processor can bypass again once preview finished", proc.canBypass())
    }

    @Test
    fun dropPreviewOverMusicAddsAudibleContrastWithoutClipping() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings(dropTrimDb = 3f, autoBalance = true)
        assertTrue(proc.schedulePreview(2L, "dj_1", mode = QoreDjPreviewMode.OVER_MUSIC))
        var maxPeak = 0f
        var totalDiff = 0.0
        for (b in 0 until 45) {
            val dry = sineBlock(2048, amp = 0.30f, startFrame = b * 2048)
            val out = feed(proc, dry)
            maxPeak = maxOf(maxPeak, peak(out))
            totalDiff += diffRms(out, dry)
        }
        assertTrue("OVER_MUSIC preview must render audible drop delta", totalDiff / 45.0 > 0.04)
        assertTrue("No clipping in OVER_MUSIC ($maxPeak)", maxPeak <= 1.0f)
        val tele = proc.previewBusTelemetry()
        assertTrue((tele.activeRms ?: 0f) > 0.05f)
    }

    @Test
    fun dropPreviewPlusTenDbClearlyLouderThanZeroDbWithoutClipping() {
        fun runAt(trimDb: Float): Pair<Float, Float> {
            val proc = configuredProcessor()
            proc.mixerSettings = QoreDjMixerSettings(dropTrimDb = trimDb, autoBalance = false)
            assertTrue(proc.schedulePreview(3L, "club_sub_drop", mode = QoreDjPreviewMode.OVER_MUSIC))
            var maxP = 0f
            for (b in 0 until 55) {
                val out = feed(proc, sineBlock(2048, amp = 0.15f, startFrame = b * 2048))
                maxP = maxOf(maxP, peak(out))
            }
            return (proc.previewBusTelemetry().activeRms ?: 0f) to maxP
        }
        val (rms0, peak0) = runAt(0f)
        val (rms10, peak10) = runAt(10f)
        assertTrue("+10 dB drop activeRms ($rms10) must be substantially louder than 0 dB ($rms0)", rms10 > rms0 * 1.45f)
        assertTrue("0 dB peak safe ($peak0)", peak0 <= 1.0f)
        assertTrue("+10 dB peak safe ($peak10)", peak10 <= 1.0f)
    }

    @Test
    fun hotSliderDragMidDropUpdatesAmplitudeWithoutReArming() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings(dropTrimDb = -15f, autoBalance = false)
        assertTrue(proc.schedulePreview(4L, "dj_7", mode = QoreDjPreviewMode.SOLO))

        var earlyDiff = 0.0
        for (b in 0 until 4) {
            val dry = sineBlock(1024, amp = 0.0f)
            val out = feed(proc, dry)
            earlyDiff += rms(out)
        }
        proc.mixerSettings = QoreDjMixerSettings(dropTrimDb = 10f, autoBalance = false)
        var lateDiff = 0.0
        var maxP = 0f
        for (b in 4 until 12) {
            val dry = sineBlock(1024, amp = 0.0f)
            val out = feed(proc, dry)
            lateDiff += rms(out)
            maxP = maxOf(maxP, peak(out))
        }
        assertTrue("Hot slider +10 dB ($lateDiff) must be much louder than -15 dB ($earlyDiff)", lateDiff / 8.0 > (earlyDiff / 4.0) * 2.0)
        assertTrue("No clipping during hot slider drag ($maxP)", maxP <= 1.0f)
    }

    @Test
    fun dropMutedBlocksPreviewWithMutedOutputReason() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings(dropMuted = true)
        assertFalse(proc.schedulePreview(5L, "dj_1"))
        val tele = proc.previewBusTelemetry()
        assertEquals(QoreDjEventStatus.FAILED, tele.status)
        assertEquals("muted_output", tele.reason)
    }

    @Test
    fun beatPreviewRendersAudiblePercussionRespectsPlusTenDbAndStopsCleanly() {
        fun runBeat(trimDb: Float): Float {
            val proc = configuredProcessor()
            proc.mixerSettings = QoreDjMixerSettings(beatTrimDb = trimDb, autoBalance = false)
            assertTrue(proc.schedulePreviewBeat(6L, pattern = "club", beatMs = 468.75, mode = QoreDjPreviewMode.OVER_MUSIC))
            for (b in 0 until 25) {
                val out = feed(proc, sineBlock(2048, amp = 0.15f, startFrame = b * 2048))
                assertTrue(peak(out) <= 1.0f)
            }
            val r = proc.previewBusTelemetry().activeRms ?: 0f
            proc.stopPreview()
            assertEquals(QoreDjEventStatus.CANCELLED, proc.previewBusTelemetry().status)
            val dry = sineBlock(1024, amp = 0.25f)
            val after = feed(proc, dry)
            assertTrue("After stopPreview, output must match dry", diffRms(dry, after) < 0.005)
            return r
        }
        val rms0 = runBeat(0f)
        val rms10 = runBeat(10f)
        assertTrue("Beat preview 0 dB must be audible ($rms0)", rms0 > 0.04f)
        assertTrue("Beat preview +10 dB ($rms10) must exceed 0 dB ($rms0)", rms10 > rms0 * 1.4f)
    }

    @Test
    fun fxPreviewRendersAudibleBackspinEchoAndFilterAndStopsCleanly() {
        var token = 10L
        for (style in listOf(CrossmixStyle.Backspin, CrossmixStyle.EchoOut, CrossmixStyle.FilterSweep)) {
            val proc = configuredProcessor()
            proc.mixerSettings = QoreDjMixerSettings(fxDepth = 1f)
            assertTrue(proc.schedulePreviewFx(token++, style = style, mode = QoreDjPreviewMode.OVER_MUSIC))
            var totalDiff = 0.0
            for (b in 0 until 20) {
                val dry = sineBlock(2048, amp = 0.30f, freqHz = 330.0, startFrame = b * 2048)
                val out = feed(proc, dry)
                assertTrue(peak(out) <= 1.0f)
                totalDiff += diffRms(dry, out)
            }
            assertTrue("FX preview $style must audibly transform PCM ($totalDiff)", totalDiff / 20.0 > 0.03)
            proc.stopPreview()
            assertEquals(QoreDjEventStatus.CANCELLED, proc.previewBusTelemetry().status)
        }
    }

    @Test
    fun filterPreviewAttenuatesLowBandAndRestoresDryOnStop() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings(fxDepth = 1f)
        assertTrue(proc.schedulePreviewFx(99L, style = CrossmixStyle.FilterSweep, mode = QoreDjPreviewMode.OVER_MUSIC))
        for (b in 0 until 30) {
            val dry = sineBlock(2048, amp = 0.30f, freqHz = 330.0, startFrame = b * 2048)
            val out = feed(proc, dry)
            if (b == 28) assertTrue("Filter sweep must actually cut this low band, not merely add a boost", rms(out) < rms(dry) * 0.5)
        }
        proc.stopPreview()
        val dry = sineBlock(2048, amp = 0.30f, freqHz = 330.0, startFrame = 30 * 2048)
        assertTrue("Stopping filter preview must restore dry PCM", diffRms(dry, feed(proc, dry)) < 0.005)
    }

    @Test
    fun manualPreviewNeverResetsSessionBeatOrSessionDropTelemetry() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings.Default
        proc.onStreamOffset(0L)
        proc.onInputTimestamp(0L)
        assertTrue(proc.scheduleIdleBeat(token = 100L, anchorMediaMs = 0.0, beatMs = 468.75, pulseCount = 16, pattern = "club", energy = 0.8f, vocalSafe = false, intensity = 1f))
        assertTrue(proc.scheduleOpening(token = 101L, presetId = "dj_8", intensity = 1f))
        for (b in 0 until 60) {
            proc.onInputTimestamp((b.toLong() * 2048L * 1_000_000L) / sampleRate)
            feed(proc, sineBlock(2048, amp = 0.20f, startFrame = b * 2048))
        }
        val beatBefore = proc.beatBusTelemetry()
        val dropBefore = proc.sessionDropBusTelemetry()
        assertTrue("Session beat must have measured RMS before preview (${beatBefore.activeRms})", (beatBefore.activeRms ?: 0f) > 0.01f)
        assertTrue("Session opening drop must have measured RMS before preview (${dropBefore.activeRms})", (dropBefore.activeRms ?: 0f) > 0.01f)

        assertTrue(proc.schedulePreview(102L, "club_laser_sweep", mode = QoreDjPreviewMode.SOLO))
        for (b in 0 until 40) {
            proc.onInputTimestamp(((60 + b).toLong() * 2048L * 1_000_000L) / sampleRate)
            feed(proc, sineBlock(2048, amp = 0.20f, startFrame = (60 + b) * 2048))
        }
        val beatAfter = proc.beatBusTelemetry()
        val dropAfter = proc.sessionDropBusTelemetry()
        val previewAfter = proc.previewBusTelemetry()

        assertTrue("Beat bus must NOT be reset by manual preview", (beatAfter.activeRms ?: 0f) > 0.01f)
        assertEquals("Session drop bus must NOT be reset by manual preview", dropBefore.activeRms, dropAfter.activeRms)
        assertTrue("Preview bus must record its own RMS", (previewAfter.activeRms ?: 0f) > 0.02f)
    }

    @Test
    fun incompatibleFormatRejectsPreviewWithRouteIncompatibleReason() {
        val proc = CrossmixTransitionAudioProcessor()
        assertFalse(proc.schedulePreview(200L, "dj_1"))
        val tele = proc.previewBusTelemetry()
        assertEquals(QoreDjEventStatus.FAILED, tele.status)
        assertEquals("route_incompatible_format", tele.reason)
    }

    @Test
    fun activeMixRejectsPreviewWithMixingInProgressReason() {
        val proc = configuredProcessor()
        val script = CrossmixTransitionAudioProcessor.Script(
            role = CrossmixRole.Outgoing,
            performanceMode = true,
            energy = 0.8f,
            vocalSafe = false,
            beatMatched = true,
            dropPresetId = null,
            style = CrossmixStyle.EchoOut,
            variation = 0,
            lengthBeats = 8f,
            anchorMs = 0.0,
            mediaPerBeatMs = 500.0,
            musicalBeatMs = 500.0,
            endBeat = 12f,
            calibrationMs = 0.0,
            calibrationNanos = 0L,
            yieldAmount = 0f,
            swapBeat = 4f,
        )
        proc.arm(script)
        assertFalse(proc.schedulePreview(201L, "dj_1"))
        assertEquals("mixing_in_progress", proc.previewBusTelemetry().reason)
    }

    @Test
    fun outgoingShareZeroPreservesWetEchoTail() {
        val proc = configuredProcessor()
        proc.mixerSettings = QoreDjMixerSettings(fxDepth = 1f)
        proc.onStreamOffset(0L)
        val script = CrossmixTransitionAudioProcessor.Script(
            role = CrossmixRole.Outgoing,
            performanceMode = true,
            energy = 0.8f,
            vocalSafe = false,
            beatMatched = true,
            dropPresetId = null,
            style = CrossmixStyle.EchoOut,
            variation = 0,
            lengthBeats = 8f,
            anchorMs = 0.0,
            mediaPerBeatMs = 500.0,
            musicalBeatMs = 500.0,
            endBeat = 16f,
            calibrationMs = 0.0,
            calibrationNanos = System.nanoTime(),
            yieldAmount = 0f,
            swapBeat = 8f,
        )
        proc.arm(script)
        for (b in 0 until 94) {
            proc.onInputTimestamp((b.toLong() * 2048L * 1_000_000L) / sampleRate)
            feed(proc, sineBlock(2048, amp = 0.35f, startFrame = b * 2048))
        }
        var tailRms = 0.0
        for (b in 0 until 20) {
            proc.onInputTimestamp(((94 + b).toLong() * 2048L * 1_000_000L) / sampleRate)
            val out = feed(proc, ShortArray(2048 * channels))
            tailRms = maxOf(tailRms, rms(out))
        }
        assertTrue("EchoOut wet tail must survive when dry share == 0f (tailRms=$tailRms)", tailRms > 0.005)
    }

    @Test
    fun fxDepthZeroSuppressesWetFxWhilePreservingDryCrossfade() {
        fun tailAt(fxDepth: Float): Double {
            val proc = configuredProcessor()
            proc.mixerSettings = QoreDjMixerSettings(fxDepth = fxDepth)
            proc.onStreamOffset(0L)
            val script = CrossmixTransitionAudioProcessor.Script(
                role = CrossmixRole.Outgoing,
                performanceMode = true,
                energy = 0.8f,
                vocalSafe = false,
                beatMatched = true,
                dropPresetId = null,
                style = CrossmixStyle.EchoOut,
                variation = 0,
                lengthBeats = 8f,
                anchorMs = 0.0,
                mediaPerBeatMs = 500.0,
                musicalBeatMs = 500.0,
                endBeat = 16f,
                calibrationMs = 0.0,
                calibrationNanos = System.nanoTime(),
                yieldAmount = 0f,
                swapBeat = 8f,
            )
            proc.arm(script)
            for (b in 0 until 94) {
                proc.onInputTimestamp((b.toLong() * 2048L * 1_000_000L) / sampleRate)
                feed(proc, sineBlock(2048, amp = 0.35f, startFrame = b * 2048))
            }
            var maxTail = 0.0
            for (b in 0 until 12) {
                proc.onInputTimestamp(((94 + b).toLong() * 2048L * 1_000_000L) / sampleRate)
                val out = feed(proc, ShortArray(2048 * channels))
                maxTail = maxOf(maxTail, rms(out))
            }
            return maxTail
        }
        val wetOff = tailAt(0f)
        val wetOn = tailAt(1f)
        assertTrue("fxDepth=1 must produce much stronger wet echo tail ($wetOn) than fxDepth=0 ($wetOff)", wetOn > wetOff * 4.0)
    }

    @Test
    fun beatTrimPlusTenDbInTransitionIncreasesBeatBusRms() {
        fun transitionBeatRms(beatTrimDb: Float): Float {
            val proc = configuredProcessor()
            proc.mixerSettings = QoreDjMixerSettings(beatTrimDb = beatTrimDb, autoBalance = false)
            proc.onStreamOffset(0L)
            val script = CrossmixTransitionAudioProcessor.Script(
                role = CrossmixRole.Outgoing,
                performanceMode = true,
                energy = 0.85f,
                vocalSafe = false,
                beatMatched = true,
                dropPresetId = null,
                style = CrossmixStyle.ClubSweep,
                variation = 0,
                lengthBeats = 8f,
                anchorMs = 0.0,
                mediaPerBeatMs = 468.75,
                musicalBeatMs = 468.75,
                endBeat = 10f,
                calibrationMs = 0.0,
                calibrationNanos = System.nanoTime(),
                yieldAmount = 0f,
                swapBeat = 4f,
            )
            proc.arm(script)
            for (b in 0 until 80) {
                proc.onInputTimestamp((b.toLong() * 2048L * 1_000_000L) / sampleRate)
                val out = feed(proc, sineBlock(2048, amp = 0.18f, startFrame = b * 2048))
                assertTrue(peak(out) <= 1.0f)
            }
            return proc.layerTelemetry().beat.rms
        }
        val r0 = transitionBeatRms(0f)
        val r10 = transitionBeatRms(10f)
        assertTrue("Transition beat RMS at +10 dB ($r10) must exceed 0 dB ($r0)", r10 > r0 * 1.4f)
    }

    @Test
    fun canBypassTracksSessionBeatOpeningAndPreviewStates() {
        val proc = configuredProcessor()
        assertTrue("Idle configured processor can bypass", proc.canBypass())
        proc.onStreamOffset(0L)
        proc.onInputTimestamp(0L)
        assertTrue(proc.scheduleIdleBeat(token = 300L, anchorMediaMs = 0.0, beatMs = 468.75, pulseCount = 16, pattern = "club", energy = 0.8f, vocalSafe = false, intensity = 1f))
        assertFalse("Active session beat disables bypass", proc.canBypass())
        proc.cancelIdleBeat()
        assertTrue("Cancelling session beat re-enables bypass", proc.canBypass())

        assertTrue(proc.schedulePreview(301L, "dj_9"))
        assertFalse("Armed preview disables bypass", proc.canBypass())
        proc.stopPreview()
        assertTrue("Stopped preview re-enables bypass", proc.canBypass())
    }

    @Test
    fun nativeAnalysisPolicyDiagnosesExactDeckSkipReasons() {
        assertEquals(
            "budget_paused",
            NativeAnalysisPolicy.diagnoseDeckRhythm(null, "budget_paused", false),
        )
        assertEquals(
            "retry_cooldown",
            NativeAnalysisPolicy.diagnoseDeckRhythm(null, "retry_cooldown", false),
        )
        assertEquals(
            "queue_full",
            NativeAnalysisPolicy.diagnoseDeckRhythm(null, "queue_full", false),
        )
        assertEquals(
            "source_unavailable",
            NativeAnalysisPolicy.diagnoseDeckRhythm(null, "source_unavailable: missing local config", false),
        )
    }

    @Test
    fun contextualDropsTriggerForEnergyLiftAndRespectGuards() {
        assertTrue(
            CrossmixDjDrops.shouldTriggerContextual(
                transitionsSinceLastDrop = 1,
                energyDelta = 0.20f,
                vocalActive = false,
                clockSpeechActive = false,
                isSessionOpening = false,
            ),
        )
        assertFalse(
            CrossmixDjDrops.shouldTriggerContextual(
                transitionsSinceLastDrop = 3,
                energyDelta = 0.25f,
                vocalActive = false,
                clockSpeechActive = true,
                isSessionOpening = false,
            ),
        )
        assertFalse(
            CrossmixDjDrops.shouldTriggerContextual(
                transitionsSinceLastDrop = 3,
                energyDelta = 0.25f,
                vocalActive = true,
                clockSpeechActive = false,
                isSessionOpening = false,
            ),
        )
    }

    @Test
    fun beatPlayerPhraseRawSampleCoversAllFourPatterns() {
        val player = CrossmixBeatPlayer.prepare(CrossmixRole.Incoming, CrossmixStyle.ClubSweep, sampleRate, 468.75, 0.85f, false)
        assertNotNull(player)
        val p = player!!
        for (pattern in listOf("club", "latin", "build", "chill")) {
            var peakVal = 0f
            var sumSq = 0.0
            val total = 48_000
            for (i in 0 until total step 4) {
                val s = p.phraseRawSample(i.toLong(), 8, pattern)
                peakVal = maxOf(peakVal, abs(s))
                sumSq += s * s
            }
            val r = sqrt(sumSq / (total / 4))
            assertTrue("Pattern $pattern must produce non-zero percussion ($r)", r > 0.02)
            assertTrue("Pattern $pattern must stay bounded ($peakVal)", peakVal <= 2.5f)
        }
    }

    @Test
    fun monitorSnapshotRelativeDbAndReasonTranslationsWorkInEsAndEn() {
        assertEquals("+6.0 dB", relativeDbText(0.40f, 0.20f))
        assertEquals("—", relativeDbText(null, 0.20f))

        val codes = listOf(
            "budget_paused",
            "retry_cooldown",
            "queue_full",
            "route_incompatible_format",
            "mixing_in_progress",
            "muted_output",
            "user_stopped",
        )
        for (code in codes) {
            val es = reasonText(code, spanish = true)
            val en = reasonText(code, spanish = false)
            assertTrue("Spanish translation missing for $code", es.isNotBlank() && es != code)
            assertTrue("English translation missing for $code", en.isNotBlank() && en != code)
        }
        val report = DjQoreMonitorSnapshot(outgoingAnalysisReason = "budget_paused", incomingAnalysisReason = "queue_full").privateReport()
        assertTrue(report.contains("paused") || report.contains("busy"))
    }

    @Test
    fun previewLifecycleTransitionsThroughArmedRenderingAndCancelled() {
        val proc = configuredProcessor()
        assertTrue(proc.schedulePreview(400L, "dj_9", mode = QoreDjPreviewMode.SOLO))
        assertEquals(QoreDjEventStatus.ARMED, proc.previewBusTelemetry().status)
        feed(proc, sineBlock(1024, amp = 0.2f))
        assertEquals(QoreDjEventStatus.RENDERING, proc.previewBusTelemetry().status)
        proc.stopPreview()
        assertEquals(QoreDjEventStatus.CANCELLED, proc.previewBusTelemetry().status)
        assertEquals("user_stopped", proc.previewBusTelemetry().reason)
    }
    @Test
    fun liveSessionNominalBeatUsesCalibratedPathWithoutMovingSlider() {
        fun layer(dynamic: Boolean): Float {
            val proc = configuredProcessor()
            proc.dynamicSessionMixer = dynamic
            proc.mixerSettings = QoreDjMixerSettings.Default
            proc.onStreamOffset(0L)
            assertTrue(proc.scheduleIdleBeat(901L, 0.0, 500.0, 8, "club", .8f, false, 1f))
            for (b in 0 until 36) {
                proc.onInputTimestamp(b.toLong() * 2048L * 1_000_000L / sampleRate)
                feed(proc, sineBlock(2048, .25f, startFrame = b * 2048))
            }
            return proc.beatBusTelemetry().activeRms
        }
        val old = layer(false)
        val calibrated = layer(true)
        assertTrue("Nominal live beat must use calibrated gain ($old -> $calibrated)", calibrated > old)
    }

    @Test
    fun selectedFxPreviewsProduceDifferentPcm() {
        fun signature(style: CrossmixStyle): Int {
            val proc = configuredProcessor()
            assertTrue(proc.schedulePreviewFx(902L, style, QoreDjPreviewMode.OVER_MUSIC))
            var digest = 1
            for (b in 0 until 36) {
                val dry = sineBlock(2048, .30f, 371.0, b * 2048)
                digest = 31 * digest + feed(proc, dry).contentHashCode()
            }
            return digest
        }
        val signatures = listOf(CrossmixStyle.Backspin, CrossmixStyle.TapeStop, CrossmixStyle.RewindWash,
            CrossmixStyle.EchoOut, CrossmixStyle.FilterSweep, CrossmixStyle.DrumRollRelease,
            CrossmixStyle.ReverbWash).map(::signature)
        assertEquals("FX selector must not play one mislabeled effect", signatures.size, signatures.toSet().size)
    }

}
