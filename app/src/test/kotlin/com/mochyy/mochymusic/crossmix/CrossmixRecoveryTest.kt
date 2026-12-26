package com.mochyy.mochymusic.crossmix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossmixRecoveryTest {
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

    @Test fun unmeasuredPairRotatesContinuousFxWithoutPretendingToLock() {
        val rotation = CrossmixPerformanceRotation()
        val styles = List(15) {
            val plan = CrossmixPlanner.plan(a.copy(analysis = null), b.copy(analysis = null), performance, rotation.snapshot())
            rotation.record(plan.style)
            plan.style
        }
        assertTrue("Expected at least 3 distinct continuous styles, got ${styles.distinct()}", styles.distinct().size >= 3)
        assertTrue(styles.all { it.blendsBoth })
        assertTrue(styles.zipWithNext().none { it.first == it.second })
    }

    private val hot = a.copy(analysis = track(.8f))
    private val entry = b.copy(analysis = track(.8f))
    private val roll = performance.copy(style = CrossmixStyle.DrumRollRelease)

    @Test fun peakRisesAndResolvesOnMediaBeats() {
        val plan = CrossmixPlanner.plan(hot, entry, roll)
        val steps = (-1..plan.lengthBeats + 1).map { plan.tempoFactorAt(it.toFloat()) }
        assertEquals(1f, steps.first(), 0f)
        assertEquals(1.55f, steps.max(), .001f)
        assertEquals(1f, steps.last(), 0f)
        assertEquals(steps, steps.reversed())
        assertEquals(5, steps.distinct().size)
    }

    @Test fun acceleratedDeckRatesKeepLandingAndStayBounded() {
        val fast = track(.8f).copy(bpm = 125f, beatsMs = LongArray(417) { it * 480L })
        val plan = CrossmixPlanner.plan(hot, b.copy(analysis = fast), roll)
        assertTrue(plan.beatMatched && plan.outSpeed > 1f && plan.targetPeakTempo > 1.4f)
        for (step in 0..plan.lengthBeats) {
            val boost = plan.tempoFactorAt(step.toFloat())
            assertTrue(plan.outSpeed * boost <= 1.6001f)
            assertEquals(plan.outBeatMs / (boost * plan.outSpeed), plan.inMediaPerBeat / (boost * plan.inSpeed), .01)
        }
        assertEquals(plan.inCueMs.toDouble(), plan.inMediaAt(plan.effectiveSwapBeat), .01)
    }

    @Test fun disabledStretchStillAllowsAnEffectAtNativeRate() {
        val plan = CrossmixPlanner.plan(hot, entry, roll.copy(stretches = false))
        assertEquals(roll.style, plan.style)
        assertEquals("tempo_restricted", plan.fallbackReason)
        assertEquals(1f, plan.tempoFactorAt(plan.effectiveSwapBeat), 0f)
    }

    @Test fun vocalPeakOutsideSwapProtectsWholeRamp() {
        val normal = CrossmixPlanner.plan(hot, entry, roll)
        val vocal = FloatArray(200)
        vocal[(normal.outStartMs / 1000).toInt()] = 1f
        val plan = CrossmixPlanner.plan(a.copy(analysis = track(.8f).copy(vocal = vocal)), entry, roll)
        assertTrue(plan.vocalSafe)
        assertEquals(1f, plan.targetPeakTempo, 0f)
        assertEquals("vocal_or_unmeasured", plan.fallbackReason)
    }

    @Test fun incompatibleTemposUseTimedOverlapStartingAtFirstSound() {
        val inc = track().copy(bpm = 90f, leadingSilenceEndMs = 900)
        val plan = CrossmixPlanner.plan(a, b.copy(analysis = inc), performance)
        assertEquals("incompatible_bpm", plan.fallbackReason)
        assertFalse(plan.beatMatched)
        assertEquals(900L, plan.inStartMs)
        assertTrue(plan.style.blendsBoth && plan.style.isPerformance)
        assertEquals(1f, plan.inSpeed, 0f)
        assertEquals(1f, plan.outSpeed, 0f)
    }

    @Test fun unmeasuredVocalsPreventSpeedEvenOnStrongGrids() {
        val plan = CrossmixPlanner.plan(hot, entry.copy(analysis = track(.8f).copy(vocal = floatArrayOf())),
            performance.copy(style = CrossmixStyle.ClubSweep))
        assertTrue(plan.beatMatched && plan.vocalSafe)
        assertEquals(1f, plan.targetPeakTempo, 0f)
    }

    @Test fun explicitTasteChangesFirstChoiceButCannotRepeatLast() {
        val unknown = a.copy(analysis = null)
        val taste = CrossmixDjTaste()
        repeat(6) { taste.recordFeedback(MergeFxFamily.RISER_IMPACT, true) }
        val first = CrossmixPlanner.plan(unknown, b, performance, tasteBias = taste::biasFor)
        val next = CrossmixPlanner.plan(unknown, b, performance, listOf(first.style), taste::biasFor)
        assertEquals(CrossmixStyle.ReverseCymbal, first.style)
        assertFalse(next.style == first.style)
    }
}
