package com.mochyy.mochymusic.crossmix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossmixDjBrainTest {
    private fun analysis(bpm: Float = 124f, key: String = "8A", energy: Float = 0.70f) = TrackAnalysis(
        analyzedMs = 200_000, complete = true, bpm = bpm, bpmConfidence = 0.96f,
        beatsMs = LongArray(400) { (it * (60_000.0 / bpm)).toLong() },
        barBeats = IntArray(100) { it * 4 },
        sectionBars = intArrayOf(0, 8, 16), key = key, keyConfidence = 0.95f,
        leadingSilenceEndMs = 0, trailingSilenceStartMs = 200_000,
        energy = FloatArray(200) { energy }, bass = FloatArray(200) { 0.6f },
        brightness = FloatArray(200) { 0.5f }, vibe = Vibe(energy, 0.8f, 0.5f, 0.6f, false),
        vocal = FloatArray(200) { 0f },
    )

    @Test fun brainLifecycleOnlyConsumesFamilyWhenAudibleFxRendered() {
        val brain = CrossmixDjBrain()
        assertEquals(DjSessionPhase.OFF, brain.monitorState().phase)
        brain.activate()
        assertEquals(DjSessionPhase.READY, brain.monitorState().phase)
        val plan = DjTransitionPlan(
            pairId = "a->b", transportEpoch = 4L, seed = 42,
            style = CrossmixStyle.ClubSweep, family = MergeFxFamily.FILTER_BASS_SWAP,
            beatMatched = true, measuredOutBpm = 124f, measuredInBpm = 124f, targetPeakTempo = 1.50f,
        )
        brain.armPlan(plan)
        assertEquals(DjSessionPhase.ARMED, brain.monitorState().phase)
        assertFalse(brain.markAudibleFxRendered("a->b", epoch = 3L))
        assertTrue(brain.familyHistory().isEmpty())

        assertTrue(brain.markAudibleFxRendered("a->b", epoch = 4L, outEnergy = 0.72f))
        assertEquals(listOf(MergeFxFamily.FILTER_BASS_SWAP), brain.familyHistory())
        assertEquals(1, brain.monitorState().sessionTransitions)
        assertTrue(brain.monitorState().wetRendered)

        brain.transitionTo(DjSessionPhase.CANCEL, fallbackReason = "user_seek")
        assertEquals("user_seek", brain.monitorState().fallbackReason)
        assertFalse(brain.monitorState().wetRendered)
    }

    @Test fun brainRotatesExpressiveFamiliesWithoutImmediateRepeat() {
        val scores = mapOf(
            CrossmixStyle.SignatureEchoDrop to 5.0f,
            CrossmixStyle.ClubSweep to 4.8f,
            CrossmixStyle.DrumRollRelease to 4.6f,
            CrossmixStyle.SilkBlend to 6.0f, // Legacy fade must not crowd out expressive Performance recipes
        )
        val first = CrossmixDjBrain.chooseExpressive(scores, emptyList(), emptyList(), seed = 10)
        assertNotNull(first)
        assertTrue(first!!.isPerformance)
        val second = CrossmixDjBrain.chooseExpressive(
            scores,
            heardStyles = listOf(first),
            heardFamilies = listOf(MergeFxFamily.of(first)),
            seed = 10,
        )
        assertNotNull(second)
        assertNotEquals(MergeFxFamily.of(first), MergeFxFamily.of(second!!))
    }

    @Test fun briefTempoPeakRespectsReliabilityVocalsAndRouteSafety() {
        assertEquals(1.55f, CrossmixDjBrain.briefTempoPeak(true, true, 0.1f, 0.7f, CrossmixStyle.DrumRollRelease), 0.001f)
        assertEquals(1f, CrossmixDjBrain.briefTempoPeak(false, true, 0.1f, 0.7f, CrossmixStyle.DrumRollRelease), 0.001f)
        assertEquals(1f, CrossmixDjBrain.briefTempoPeak(true, false, 0.1f, 0.7f, CrossmixStyle.DrumRollRelease), 0.001f)
        assertEquals(1f, CrossmixDjBrain.briefTempoPeak(true, true, 0.65f, 0.7f, CrossmixStyle.DrumRollRelease), 0.001f)
    }

    @Test fun nonBeatExpressiveStyleRotatesForIncompatibleBpm() {
        val first = CrossmixDjBrain.nonBeatExpressiveStyle(alwaysMix = true, heardStyles = emptyList(), energyDelta = 0.05f)
        assertEquals(CrossmixStyle.ReverbWash, first)
        val second = CrossmixDjBrain.nonBeatExpressiveStyle(alwaysMix = true, heardStyles = listOf(first), energyDelta = 0.05f)
        assertNotEquals(first, second)
    }

    @Test fun djSelectionRespectsQueueByDefaultAndHonorsUserPins() {
        val current = analysis(124f, "8A")
        val candidates = listOf(
            CrossmixDjSelection.Candidate(1, "clash", "ArtistA", pinnedByUser = false, analysis(90f, "2B", 0.2f)),
            CrossmixDjSelection.Candidate(2, "match", "ArtistB", pinnedByUser = false, analysis(124f, "8A", 0.7f)),
        )
        val queueChoice = CrossmixDjSelection.chooseNext(CrossmixDjSelection.Mode.RESPECT_QUEUE, current, "ArtistA", candidates)
        assertEquals(1, queueChoice?.selectedIndex)

        val pinned = candidates.mapIndexed { idx, c -> if (idx == 0) c.copy(pinnedByUser = true) else c }
        val pinnedChoice = CrossmixDjSelection.chooseNext(CrossmixDjSelection.Mode.DJ_CHOOSES, current, "ArtistA", pinned)
        assertEquals(1, pinnedChoice?.selectedIndex)
        assertEquals("pinned_by_user", pinnedChoice?.reason)

        val autoChoice = CrossmixDjSelection.chooseNext(CrossmixDjSelection.Mode.DJ_CHOOSES, current, "ArtistA", candidates)
        assertEquals(2, autoChoice?.selectedIndex)
        assertEquals("dj_harmonic_flow", autoChoice?.reason)
    }

    @Test fun djSelectionSupportsHalfAndDoubleTimeTempoRatios() {
        assertEquals(1f, CrossmixDjSelection.bestTempoRatio(128f, 64f), 0.001f)
        assertEquals(1f, CrossmixDjSelection.bestTempoRatio(70f, 140f), 0.001f)
    }

    @Test fun djTasteStoresExplicitFeedbackLocallyAndResetsCleanly() {
        val taste = CrossmixDjTaste()
        assertEquals(0f, taste.biasFor(MergeFxFamily.ECHO_RELEASE), 0.001f)
        taste.recordFeedback(MergeFxFamily.ECHO_RELEASE, liked = true)
        taste.recordFeedback(MergeFxFamily.ECHO_RELEASE, liked = true)
        taste.recordFeedback(MergeFxFamily.DRUM_ROLL, liked = false)
        assertTrue(taste.biasFor(MergeFxFamily.ECHO_RELEASE) > 0f)
        assertTrue(taste.biasFor(MergeFxFamily.DRUM_ROLL) < 0f)

        val restored = CrossmixDjTaste(taste.serialize())
        assertEquals(taste.biasFor(MergeFxFamily.ECHO_RELEASE), restored.biasFor(MergeFxFamily.ECHO_RELEASE), 0.001f)
        assertEquals(taste.biasFor(MergeFxFamily.DRUM_ROLL), restored.biasFor(MergeFxFamily.DRUM_ROLL), 0.001f)

        restored.reset()
        assertEquals(0, restored.totalVotes())
        assertEquals(0f, restored.biasFor(MergeFxFamily.ECHO_RELEASE), 0.001f)
    }

    @Test fun neuralGuideRemainsShadowDisabledWithoutTrainedWeightsAndValidatesDimensions() {
        assertEquals(1196, CrossmixNeuralGuide.TotalFloatParams)
        assertEquals(4784, CrossmixNeuralGuide.TotalBytesFp32)
        assertEquals(CrossmixNeuralGuide.Status.SHADOW_DISABLED_NO_TRAINED_MODEL, CrossmixNeuralGuide.status)
        assertNull(CrossmixNeuralGuide.scoreShadow(FloatArray(24), weights = null))

        val weights = CrossmixNeuralGuide.Weights(
            w1 = FloatArray(24 * 32) { 0.01f },
            b1 = FloatArray(32) { 0f },
            w2 = FloatArray(32 * 12) { 0.01f },
            b2 = FloatArray(12) { 0.1f },
        )
        assertTrue(weights.isValid())
        val scores = CrossmixNeuralGuide.scoreShadow(FloatArray(24) { 1f }, weights)
        assertNotNull(scores)
        assertEquals(12, scores!!.size)
        assertTrue(scores.all { it.isFinite() && it > 0.1f })
    }
}
