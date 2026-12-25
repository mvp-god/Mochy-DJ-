package com.mochyy.mochymusic.crossmix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossmixPerformancePolicyTest {
    private fun track(energy: Float = .55f, voice: Float = 0f) = TrackAnalysis(
        analyzedMs = 200_000, complete = true, bpm = 120f, bpmConfidence = .99f,
        beatsMs = LongArray(400) { it * 500L }, barBeats = IntArray(100) { it * 4 },
        sectionBars = intArrayOf(0, 8, 16), key = "8A", keyConfidence = 1f,
        leadingSilenceEndMs = 0, trailingSilenceStartMs = 200_000,
        energy = FloatArray(200) { energy }, bass = FloatArray(200) { .6f },
        brightness = FloatArray(200) { .5f }, vibe = Vibe(energy, .8f, .5f, .6f, false),
        vocal = FloatArray(200) { voice },
    )

    private val a = CrossmixTrackInput("a", 200_000L, track(), null)
    private val b = CrossmixTrackInput("b", 200_000L, track(), null)
    private val performance = CrossmixSettings(profile = CrossmixProfile.Performance)
    private val signatures = CrossmixStyle.entries.filter { it.isPerformance }

    @Test fun legacyProfilesAndDormantPins() {
        assertEquals(CrossmixProfile.Original, CrossmixProfile.from(null))
        assertEquals(CrossmixProfile.Original, CrossmixProfile.from("unknown"))
        assertEquals(CrossmixProfile.Subtle, CrossmixProfile.from("Subtle"))
        assertEquals(27, CrossmixStyle.Dampen.ordinal + 1)
        assertEquals(6, signatures.size)
        for (style in signatures) {
            assertNull(CrossmixProfile.Original.pinned(style.name, true))
            assertNull(CrossmixProfile.Subtle.pinned(style.name, true))
            assertNull(CrossmixProfile.Performance.pinned(style.name, false))
            assertEquals(style, CrossmixProfile.Performance.pinned(style.name, true))
        }
    }

    @Test fun originalMatches34412GoldenPlanWithOrWithoutHistory() {
        val golden = CrossmixPlan(
            style = CrossmixStyle.BassSwap, variation = 1, lengthBeats = 16, swapBeat = 8,
            outStartMs = 188_000, outBeatMs = 500.0, inCueMs = 16_000, inMediaPerBeat = 500.0,
            inSpeed = 1f, beatMatched = true, inStartBeat = -4f,
        )
        assertEquals(golden, CrossmixPlanner.plan(a, b))
        assertEquals(golden, CrossmixPlanner.plan(a, b, history = listOf(golden.style)))
    }

    @Test fun allSixPlayWithContinuousMixAndPinnedStylesIgnoreRotation() {
        for (style in signatures) {
            val plan = CrossmixPlanner.plan(a, b, performance.copy(style = style), listOf(style))
            assertEquals(style, plan.style)
            assertTrue(plan.beatMatched && style.blendsBoth)
            assertTrue(plan.inStartMs >= 0 && plan.inStartMs <= plan.inCueMs)
        }
        val manual = CrossmixSettings(style = CrossmixStyle.Backspin, profile = CrossmixProfile.Subtle)
        assertEquals(CrossmixStyle.Backspin, CrossmixPlanner.plan(a, b, manual).style)
    }

    @Test fun rotationUsesActualHeardStylesAndResetsAtSessionEnd() {
        val rotation = CrossmixPerformanceRotation()
        val first = CrossmixPlanner.plan(a, b, performance, rotation.snapshot())
        assertEquals(first, CrossmixPlanner.plan(a, b, performance, rotation.snapshot()))
        assertTrue(rotation.snapshot().isEmpty())
        val styles = List(16) {
            val next = CrossmixPlanner.plan(a, b, performance, rotation.snapshot())
            assertTrue(next.style.blendsBoth)
            rotation.record(next.style)
            next.style
        }
        assertTrue(styles.containsAll(signatures))
        assertTrue(styles.zipWithNext().none { it.first == it.second })
        assertEquals(styles.distinct().size, rotation.snapshot().size)
        rotation.clear()
        assertEquals(first, CrossmixPlanner.plan(a, b, performance, rotation.snapshot()))
    }

    @Test fun twoCymbalsDoNotFollowOneAnotherWhileAnotherFamilyFits() {
        val scores = mapOf(CrossmixStyle.ReverseCymbal to 4f, CrossmixStyle.ClubSweep to 3f)
        val history = listOf(CrossmixStyle.ClubSweep, CrossmixStyle.SignatureEchoDrop)
        assertEquals(CrossmixStyle.ClubSweep, CrossmixPerformancePolicy.choose(scores, history, 3))
    }

    @Test fun noGridOrLowConfidenceCannotTriggerAnAccent() {
        for (analysis in listOf(null, track().copy(bpmConfidence = .2f), track().copy(beatsMs = longArrayOf()))) {
            val plan = CrossmixPlanner.plan(a, b.copy(analysis = analysis), performance)
            assertTrue(plan.style.isPerformance && plan.vocalSafe)
            assertFalse(MergeFxFamily.of(plan.style).requiresBeatGrid)
            assertFalse(plan.beatMatched)
        }
        val noBeat = a.copy(analysis = null)
        val next = CrossmixPlanner.plan(noBeat, b, performance, listOf(CrossmixStyle.FilterSweep))
        assertTrue(next.style.isPerformance && !next.beatMatched && next.vocalSafe)
    }

    @Test fun stuntsOffAndSubtleExcludeSignatureEffects() {
        val subtle = performance.copy(profile = CrossmixProfile.Subtle)
        assertEquals(8, CrossmixStyle.entries.count { subtle.profile.allowsAutomatic(it, true) })
        for (settings in listOf(subtle, performance.copy(stunts = false))) {
            val rotation = CrossmixPerformanceRotation()
            repeat(6) {
                val style = CrossmixPlanner.plan(a, b, settings, rotation.snapshot()).style
                assertFalse(style.isPerformance)
                rotation.record(style)
            }
        }
    }

    @Test fun percussionRequiresInstrumentalEvidence() {
        for (vocal in listOf(FloatArray(0), FloatArray(200) { .95f })) {
            val sung = a.copy(analysis = track().copy(vocal = vocal))
            for (style in listOf(CrossmixStyle.DrumRollRelease, CrossmixStyle.BeatLoopImpact)) {
                assertFalse(CrossmixPlanner.plan(sung, b, performance.copy(style = style)).style == style)
            }
        }
    }
}
