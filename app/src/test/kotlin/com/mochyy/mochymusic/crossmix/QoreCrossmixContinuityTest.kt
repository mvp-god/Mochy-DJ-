package com.mochyy.mochymusic.crossmix

import com.mochyy.mochymusic.playback.AdaptiveCrossmixPolicy
import com.mochyy.mochymusic.playback.QoreSessionTempo
import com.mochyy.mochymusic.playback.audio.CrossmixMasterBalance
import com.mochyy.mochymusic.playback.audio.SmartBufferPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.5.10 Objective B regression suite covering synthetic multi-BPM fixtures (85/95/112/126/132/140),
 * contrasting BPMs, missing grids, 1.06x base tempo, base-mute independence, synthetic PCM headroom,
 * audible vs planned tracking, thermal/metered policy, and 30+ handoff stability.
 */
class QoreCrossmixContinuityTest {

    @After fun resetTempo() { QoreSessionTempo.boost = false }

    private fun syntheticAnalysis(
        bpm: Float,
        durationMs: Long = 180_000L,
        energyLevel: Float = 0.72f,
        vocalLevel: Float = 0.10f,
    ): TrackAnalysis {
        val beatMs = 60_000.0 / bpm
        val count = (durationMs / beatMs).toInt().coerceAtLeast(16)
        val beats = LongArray(count) { (it * beatMs).toLong() }
        val bars = IntArray((count + 3) / 4) { it * 4 }
        val sections = intArrayOf(0, (bars.size / 4).coerceAtLeast(1), (bars.size / 2).coerceAtLeast(2), (bars.size * 3 / 4).coerceAtLeast(3))
        val secs = (durationMs / 1000L).toInt()
        return TrackAnalysis(
            analyzedMs = durationMs,
            complete = true,
            bpm = bpm,
            bpmConfidence = 0.96f,
            beatsMs = beats,
            barBeats = bars,
            sectionBars = sections,
            key = "8A",
            keyConfidence = 0.85f,
            leadingSilenceEndMs = 50L,
            trailingSilenceStartMs = durationMs - 50L,
            energy = FloatArray(secs) { energyLevel },
            bass = FloatArray(secs) { energyLevel * 0.8f },
            brightness = FloatArray(secs) { 0.55f },
            vibe = Vibe(energy = energyLevel, danceability = 0.8f, brightness = 0.55f, bassWeight = energyLevel * 0.8f, minor = true),
            vocal = FloatArray(secs) { vocalLevel },
            peakRms = FloatArray(secs) { energyLevel * 0.45f },
            queenMaryRhythm = true,
            queenMaryReviewed = true,
        )
    }

    @Test fun contrastingBpmsAndSameAlbumTechnoAlwaysProduceAudibleOverlapPlan() {
        val djSettings = CrossmixSettings(profile = CrossmixProfile.Performance)

        // Exact BPM pair from 3.5.9 bug report (126.2 vs 113.3, both grids ready)
        val reportA = CrossmixTrackInput("tec_a", 180_000L, syntheticAnalysis(126.2f), null)
        val reportB = CrossmixTrackInput("tec_b", 180_000L, syntheticAnalysis(113.3f), null)
        val reportPlan = CrossmixPlanner.plan(reportA, reportB, djSettings, emptyList(), { 0f }, requireAudibleOverlap = true)
        assertTrue("Contrasting 126.2/113.3 pair must produce audible overlap", reportPlan.effectiveLengthBeats > 0)
        assertTrue("Plan start must be within outgoing track", reportPlan.outStartMs in 1_000L until 180_000L)

        // Wide contrast (85 vs 140 BPM): must NOT fake beatmatch, must still provide safe non-quantized overlap
        val slow = CrossmixTrackInput("slow_85", 180_000L, syntheticAnalysis(85f, energyLevel = 0.55f), null)
        val fast = CrossmixTrackInput("fast_140", 180_000L, syntheticAnalysis(140f, energyLevel = 0.85f), null)
        val widePlan = CrossmixPlanner.plan(slow, fast, djSettings, emptyList(), { 0f }, requireAudibleOverlap = true)
        assertFalse("Incompatible 85/140 BPM must not fake beatmatch", widePlan.beatMatched)
        assertTrue("Incompatible BPM must still produce safe overlap", widePlan.effectiveLengthBeats > 0)

        // Consecutive eligible techno tracks (126 -> 132 BPM)
        val tec1 = CrossmixTrackInput("album_tec1", 180_000L, syntheticAnalysis(126f, energyLevel = 0.8f), null)
        val tec2 = CrossmixTrackInput("album_tec2", 180_000L, syntheticAnalysis(132f, energyLevel = 0.82f), null)
        val tecPlan = CrossmixPlanner.plan(tec1, tec2, djSettings, emptyList(), { 0f }, requireAudibleOverlap = true)
        assertTrue("126->132 techno pair must beatmatch", tecPlan.beatMatched)
        assertTrue(tecPlan.effectiveLengthBeats >= 4)
    }

    @Test fun missingGridsProduceSafeNonQuantizedFallback() {
        val djSettings = CrossmixSettings(profile = CrossmixProfile.Performance)
        val noGridA = CrossmixTrackInput("nogrid_a", 180_000L, null, null)
        val noGridB = CrossmixTrackInput("nogrid_b", 180_000L, null, null)
        val plan = CrossmixPlanner.plan(noGridA, noGridB, djSettings, emptyList(), { 0f }, requireAudibleOverlap = true)
        assertFalse("Missing grids must never claim beatMatched", plan.beatMatched)
        assertTrue("Missing grids must still produce audible overlap", plan.effectiveLengthBeats > 0)
        assertTrue(plan.outStartMs in 1_000L until 180_000L)
    }

    @Test fun tempoBoostOnIsActual106BaseOffIsExact100AndNeverExceedsCeiling() {
        QoreSessionTempo.boost = false
        assertEquals(1.00f, QoreSessionTempo.Base, 0f)
        assertEquals(1.00f, QoreSessionTempo.Max, 0f)
        val offPair = QoreSessionTempo.matched(1.05f, 0.96f, factor = 1.2f, targetPeak = 1.06f)
        assertEquals(1.00f, offPair.outgoing, 0f)
        assertEquals(1.00f, offPair.incoming, 0f)

        QoreSessionTempo.boost = true
        assertEquals(1.06f, QoreSessionTempo.Base, 0.0001f)
        assertEquals(1.06f, QoreSessionTempo.Max, 0.0001f)
        val steady = QoreSessionTempo.matched(1f, 1f)
        assertEquals(1.06f, steady.outgoing, 0.0001f)
        assertEquals(1.06f, steady.incoming, 0.0001f)
        // Even with aggressive match ratio, neither deck exceeds 1.06x
        val matched = QoreSessionTempo.matched(1.08f, 1f, factor = 1.5f, targetPeak = 1.6f)
        assertTrue(matched.outgoing <= 1.06f + 1e-5f)
        assertTrue(matched.incoming <= 1.06f + 1e-5f)
        assertEquals(1.08f, matched.outgoing / matched.incoming, 0.0005f)
    }

    @Test fun baseMuteLeavesDropsAndFxActiveAndSyntheticPcmHasAudibleRmsWithoutClipping() {
        val mixer = QoreDjMixerSettings(dropTrimDb = 4f, beatTrimDb = 2f, fxDepth = 0.85f, beatMuted = true)
        assertFalse(mixer.dropMuted)
        assertEquals(0.85f, mixer.effectiveFxDepth, 0.0001f)

        // Verify synthetic PCM at 44.1 kHz and 48 kHz: base muted -> 0 gain, drop active -> audible non-zero RMS, zero clipping
        for (rate in listOf(44_100, 48_000)) {
            val frames = rate / 4 // 250 ms
            val dryRms = 0.22f
            val dropGain = CrossmixMasterBalance.dynamicBusGain(
                dryRms = dryRms, sampleActiveRms = 0.20f, targetRelDb = 0f,
                trimDb = mixer.dropTrimDb, autoBalance = mixer.autoBalance, muted = mixer.dropMuted,
            )
            val baseGain = CrossmixMasterBalance.dynamicBusGain(
                dryRms = dryRms, sampleActiveRms = 0.20f, targetRelDb = -8f,
                trimDb = mixer.beatTrimDb, autoBalance = mixer.autoBalance, muted = mixer.beatMuted,
            )
            assertEquals("Muted base must produce zero gain", 0f, baseGain, 0f)
            assertTrue("Unmuted drop must remain audible when base is muted", dropGain > 0.5f)

            var sumSq = 0.0
            var peak = 0f
            for (i in 0 until frames) {
                val dry = (0.31 * sin(2.0 * PI * 220.0 * i / rate)).toFloat()
                val dropSample = (0.28 * sin(2.0 * PI * 880.0 * i / rate)).toFloat() * dropGain
                val baseSample = (0.30 * sin(2.0 * PI * 60.0 * i / rate)).toFloat() * baseGain
                val mixed = CrossmixMasterBalance.softLimit(dry + dropSample + baseSample)
                val a = abs(mixed)
                if (a > peak) peak = a
                sumSq += (mixed * mixed).toDouble()
            }
            val rms = sqrt(sumSq / frames).toFloat()
            assertTrue("Mixed PCM must be audible at $rate Hz", rms > 0.10f)
            assertTrue("Mixed PCM must never clip (>1.0) at $rate Hz", peak <= 1.0f)
        }
    }

    @Test fun plannedDropOrTransitionDoesNotCountAsAudibleUntilPcmEvidenceArrives() {
        val brain = CrossmixDjBrain()
        brain.activate()
        val plan = DjTransitionPlan(
            pairId = "s1:a→b", transportEpoch = 1L, seed = 7,
            style = CrossmixStyle.FilterSweep, family = MergeFxFamily.FILTER_BASS_SWAP,
            beatMatched = true, measuredOutBpm = 126f, measuredInBpm = 128f, targetPeakTempo = 1.06f,
        )
        brain.armPlan(plan)
        assertEquals(0, brain.monitorState().sessionTransitions)
        assertFalse(brain.monitorState().wetRendered)
        assertNull(brain.monitorState().lastHeardFamily)

        // Wrong epoch cannot falsify audible count
        assertFalse(brain.markAudibleFxRendered("s1:a→b", epoch = 99L, outEnergy = 0.7f))
        assertEquals(0, brain.monitorState().sessionTransitions)

        // Real PCM evidence marks audible once and rotates family
        assertTrue(brain.markAudibleFxRendered("s1:a→b", epoch = 1L, outEnergy = 0.7f))
        assertEquals(1, brain.monitorState().sessionTransitions)
        assertTrue(brain.monitorState().wetRendered)
        assertEquals(MergeFxFamily.FILTER_BASS_SWAP, brain.monitorState().lastHeardFamily)
        // Duplicate evidence for same epoch is ignored
        assertFalse(brain.markAudibleFxRendered("s1:a→b", epoch = 1L, outEnergy = 0.7f))
        assertEquals(1, brain.monitorState().sessionTransitions)
    }

    @Test fun thirtySyntheticHandoffsRotateWithoutRepeatingFamilyAndRespectThermalAndMeteredPolicy() {
        val brain = CrossmixDjBrain()
        brain.activate()
        val djSettings = CrossmixSettings(profile = CrossmixProfile.Performance)
        val bpms = listOf(85f, 95f, 112f, 126f, 132f, 140f)
        val energies = listOf(0.50f, 0.65f, 0.75f, 0.82f, 0.88f, 0.70f)
        val history = mutableListOf<CrossmixStyle>()
        var lastFamily: MergeFxFamily? = null

        for (i in 0 until 32) {
            val outAnalysis = syntheticAnalysis(bpms[i % bpms.size], energyLevel = energies[i % energies.size])
            val inAnalysis = syntheticAnalysis(bpms[(i + 1) % bpms.size], energyLevel = energies[(i + 1) % energies.size])
            val plan = CrossmixPlanner.plan(
                CrossmixTrackInput("t$i", 180_000L, outAnalysis, null),
                CrossmixTrackInput("t${i + 1}", 180_000L, inAnalysis, null),
                djSettings,
                history.takeLast(8),
                { 0f },
                requireAudibleOverlap = true,
            )
            val family = MergeFxFamily.of(plan.style)
            val djPlan = DjTransitionPlan(
                pairId = "s1:t$i→t${i + 1}", transportEpoch = i.toLong() + 1L, seed = i,
                style = plan.style, family = family, beatMatched = plan.beatMatched,
                measuredOutBpm = outAnalysis.bpm, measuredInBpm = inAnalysis.bpm,
                targetPeakTempo = plan.targetPeakTempo, fallbackReason = plan.fallbackReason,
            )
            brain.armPlan(djPlan)
            assertTrue(brain.markAudibleFxRendered(djPlan.pairId, djPlan.transportEpoch, energies[i % energies.size]))
            history += plan.style
            // Verify idle creative selector never repeats the just-played family
            val idleStyle = CrossmixDjBrain.idleCreativeStyle(
                energy = energies[i % energies.size], gridReliable = true,
                last = lastFamily, planned = family, seed = i + 17, relaxed = i % 3 == 0,
            )
            if (idleStyle != null && lastFamily != null) {
                assertNotEquals(lastFamily, MergeFxFamily.of(idleStyle))
            }
            lastFamily = family
        }
        assertEquals(32, brain.monitorState().sessionTransitions)

        // Thermal level 1 separates optional warmup (false) from confirmed deck budget (true)
        val thermalLightUnmetered = SmartBufferPolicy.Environment(
            extraBudget = false, offline = false, dataSaver = false, metered = false,
            energySaver = false, connected = true, lowMemory = false, lowRamDevice = false,
            downstreamKbps = 20_000, confirmedDeckBudget = true,
        )
        assertFalse(SmartBufferPolicy.allowOptionalWork(thermalLightUnmetered))
        assertTrue(SmartBufferPolicy.allowConfirmedDeck(thermalLightUnmetered, foregroundBuffered = true, sourceLocal = false))

        // Metered network blocks remote prefetch but still allows local/cached confirmed deck
        val meteredEnv = thermalLightUnmetered.copy(metered = true)
        assertFalse(SmartBufferPolicy.allowConfirmedDeck(meteredEnv, foregroundBuffered = true, sourceLocal = false))
        assertTrue(SmartBufferPolicy.allowConfirmedDeck(meteredEnv, foregroundBuffered = true, sourceLocal = true))

        // Late deck B READY / fallback launch blockers
        assertEquals(AdaptiveCrossmixPolicy.LaunchBlocker.NOT_READY, AdaptiveCrossmixPolicy.launchBlocker(ready = false, hasError = false))
        assertNull(AdaptiveCrossmixPolicy.launchBlocker(ready = true, hasError = false))
        assertNotNull(AdaptiveCrossmixPolicy.duration(180_000L, 176_000L, 1.06f))
        assertNull(AdaptiveCrossmixPolicy.duration(180_000L, 179_500L, 1.06f))
        assertTrue(AdaptiveCrossmixPolicy.shouldExitStalledOverlap(automatic = true, hasError = false, bufferingMs = 3_500L))
    }
}
