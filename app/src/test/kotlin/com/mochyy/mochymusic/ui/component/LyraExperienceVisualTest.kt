package com.mochyy.mochymusic.ui.component

import org.junit.Assert.*
import org.junit.Test

class LyraExperienceVisualTest {
    @Test fun microphoneDecodingIsDistinctFromListeningAndCancelsOutgoingVisualPriority() {
        assertEquals(LyraVisualState.Listening,
            LyraActivityPolicy.visual(true, false, true, true, false, false, false))
        assertEquals(LyraVisualState.Thinking,
            LyraActivityPolicy.visual(true, true, true, true, false, false, false))
    }

    @Test fun speechVisualReflectsActualVoiceAndMute() {
        assertEquals(LyraVisualState.Speaking,
            LyraActivityPolicy.visual(false, false, true, true, false, false, false))
        assertEquals(LyraVisualState.Silent,
            LyraActivityPolicy.visual(false, false, true, false, false, false, false))
        assertEquals(LyraVisualState.Idle,
            LyraActivityPolicy.visual(false, false, false, true, false, false, false))
    }

    @Test fun waitingStagesRemainsVisibleWithoutInventedSpeech() {
        assertEquals(LyraVisualState.Thinking,
            LyraActivityPolicy.visual(false, false, false, true, false, true, false))
        assertEquals(LyraVisualState.Ready,
            LyraActivityPolicy.visual(false, false, false, true, false, false, true))
    }

    @Test fun qoreMotionPreferenceStopsDecorativeLyraAnimation() {
        for (state in listOf(LyraVisualState.Listening, LyraVisualState.Speaking, LyraVisualState.Thinking)) {
            assertFalse(LyraMotionPolicy.mayAnimate(state, true, true, false, 1f, motionEnabled = false))
            assertTrue(LyraMotionPolicy.mayAnimate(state, true, true, false, 1f, motionEnabled = true))
        }
    }

    @Test fun holdAndDragAreMutuallyExclusive() {
        assertTrue(LyraFloatingPolicy.isHold(3f,3f,8f))
        assertTrue(LyraFloatingPolicy.isDrag(7f,7f,8f))
        assertFalse(LyraFloatingPolicy.isDrag(0f,0f,8f))
        assertEquals(3000L,LyraHoldPolicy.DURATION_MS)
    }
    @Test fun positionIsNormalizedAndClamped() {
        assertEquals(.6f,LyraFloatingPolicy.shift(.5f,10f,100f),.001f)
        assertEquals(1f,LyraFloatingPolicy.shift(.9f,30f,100f),.001f)
        assertEquals(0f,LyraFloatingPolicy.shift(.1f,-50f,100f),.001f)
    }
    @Test fun changingSkinOrOrientationKeepsRelativePosition() {
        val p = LyraFloatingPolicy.shift(.5f,30f,300f)
        assertEquals(180f,p*300f,.001f)
        assertEquals(360f,p*600f,.001f)
    }
    @Test fun degenerateLayoutNeverProducesNan() {
        assertEquals(.5f,LyraFloatingPolicy.shift(Float.NaN,0f,0f),.001f)
        assertEquals(.2f,LyraFloatingPolicy.shift(.2f,40f,0f),.001f)
        assertEquals(.55f,LyraFloatingPolicy.fraction(Float.NaN,.55f),.001f)
    }
    @Test fun dimensionsAndOpacityAreBounded() {
        assertEquals(56,LyraFloatingPolicy.size(8))
        assertEquals(48,LyraFloatingPolicy.size(48))
        assertEquals(.55f,LyraFloatingPolicy.opacity(.1f),.001f)
        assertEquals(1f,LyraFloatingPolicy.opacity(2f),.001f)
    }
    @Test fun microphoneEnvelopeIsBounded() {
        assertNull(LyraWavePolicy.microphone(Float.NaN))
        assertEquals(0f,LyraWavePolicy.microphone(-30f)!!,.001f)
        assertEquals(1f,LyraWavePolicy.microphone(30f)!!,.001f)
    }
    @Test fun speakingAndListeningRespondToSignal() {
        assertTrue(LyraWavePolicy.amplitude("Speaking",1f)>LyraWavePolicy.amplitude("Speaking",0f))
        assertTrue(LyraWavePolicy.amplitude("Listening",.8f)>LyraWavePolicy.amplitude("Listening",.1f))
    }
    @Test fun absentVoiceSignalDoesNotFakeWave() {
        for (state in listOf("Listening", "Speaking")) {
            assertEquals(0f,LyraWavePolicy.amplitude(state,null),.001f)
            assertEquals(0f,LyraWavePolicy.amplitude(state,Float.NaN),.001f)
            assertEquals(0f,LyraWavePolicy.amplitude(state,0f),.001f)
        }
    }
    @Test fun activityMotionDoesNotDependOnRms() {
        for (state in listOf(LyraVisualState.Listening, LyraVisualState.Thinking, LyraVisualState.Speaking)) {
            assertTrue(LyraMotionPolicy.mayAnimate(state, true, true, false, 1f))
        }
        assertEquals(0f, LyraWavePolicy.amplitude("Listening", null), .001f)
        assertEquals(0f, LyraWavePolicy.amplitude("Speaking", null), .001f)
    }
    @Test fun disabledHiddenEconomyAndInactiveStatesAreStatic() {
        val state = LyraVisualState.Listening
        assertFalse(LyraMotionPolicy.mayAnimate(state, false, true, false, 1f))
        assertFalse(LyraMotionPolicy.mayAnimate(state, true, false, false, 1f))
        assertFalse(LyraMotionPolicy.mayAnimate(state, true, true, true, 1f))
        assertFalse(LyraMotionPolicy.mayAnimate(state, true, true, false, 0f))
        assertFalse(LyraMotionPolicy.mayAnimate(state, true, true, false, Float.NaN))
        assertFalse(LyraMotionPolicy.mayAnimate(LyraVisualState.Idle, true, true, false, 1f))
        assertFalse(LyraMotionPolicy.mayAnimate(LyraVisualState.Silent, true, true, false, 1f))
    }
    @Test fun boundedClockSlowsUnderPowerPressureAndResumes() {
        assertEquals(17L, LyraMotionPolicy.frameIntervalMs(true, true, false))
        assertEquals(33L, LyraMotionPolicy.frameIntervalMs(false, true, false))
        assertEquals(83L, LyraMotionPolicy.frameIntervalMs(true, false, false))
        assertEquals(1000L, LyraMotionPolicy.frameIntervalMs(true, false, true))
        assertEquals(3200L, LyraMotionPolicy.periodMs(LyraVisualState.Thinking, false, 2f))
        assertEquals(1800L, LyraMotionPolicy.periodMs(LyraVisualState.Thinking, true, 1f))
    }
    @Test fun oldOrInvalidMicrophoneSamplesExpire() {
        assertTrue(LyraMotionPolicy.freshMeter(1320L, 1000L))
        assertFalse(LyraMotionPolicy.freshMeter(1321L, 1000L))
        assertFalse(LyraMotionPolicy.freshMeter(1000L, 1001L))
        assertFalse(LyraMotionPolicy.freshMeter(1000L, 0L))
    }
    @Test fun silentAndIdleDoNotReactToStaleSignal() {
        assertEquals(LyraWavePolicy.amplitude("Silent",null),LyraWavePolicy.amplitude("Silent",1f),.001f)
        assertEquals(LyraWavePolicy.amplitude("Idle",null),LyraWavePolicy.amplitude("Idle",1f),.001f)
        assertTrue(LyraWavePolicy.amplitude("Silent",null)<LyraWavePolicy.amplitude("Idle",null))
    }

    @Test fun sevenBarMarkIsSymmetricAndFitsItsBounds() {
        assertEquals(7, LyraBarPolicy.count)
        for (state in LyraVisualState.values()) {
            for (i in 0 until LyraBarPolicy.count) {
                val h = LyraBarPolicy.height(state, i, 1f, preparing = true)
                assertTrue(h in .1f..0.61f)
                assertEquals(h, LyraBarPolicy.height(state, 6 - i, 1f, preparing = true), .001f)
            }
        }
    }
    @Test fun genuineVoiceEnvelopeExpandsEachBar() {
        for (state in listOf(LyraVisualState.Listening, LyraVisualState.Speaking)) {
            for (i in 0 until LyraBarPolicy.count) {
                val quiet = LyraBarPolicy.height(state, i, 0f)
                val strong = LyraBarPolicy.height(state, i, 1f)
                assertTrue(strong > quiet)
                assertTrue(LyraBarPolicy.height(state, i, .5f) in quiet..strong)
            }
        }
    }
    @Test fun invalidOrAbsentMeasurementsCannotRaiseBars() {
        assertEquals(0f, LyraBarPolicy.measuredLevel(null), .001f)
        assertEquals(0f, LyraBarPolicy.measuredLevel(Float.NaN), .001f)
        assertEquals(0f, LyraBarPolicy.measuredLevel(-1f), .001f)
        assertEquals(1f, LyraBarPolicy.measuredLevel(2f), .001f)
        for (state in listOf(LyraVisualState.Listening, LyraVisualState.Speaking))
            for (i in 0 until LyraBarPolicy.count)
                assertEquals(LyraBarPolicy.height(state, i, 0f),
                    LyraBarPolicy.height(state, i, Float.NaN), .001f)
    }
    @Test fun noSignalUsesTintMotionRatherThanSynthesizedAmplitude() {
        for (state in listOf(LyraVisualState.Listening, LyraVisualState.Speaking, LyraVisualState.Thinking)) {
            val a = LyraBarPolicy.opacity(state, 0, 0f, true, false)
            val b = LyraBarPolicy.opacity(state, 0, .5f, true, false)
            assertTrue(a in .66f..1f)
            assertTrue(b in .66f..1f)
            assertTrue(kotlin.math.abs(a - b) > .001f)
            assertEquals(LyraBarPolicy.opacity(state, 0, 0f, false, false),
                LyraBarPolicy.opacity(state, 0, .5f, false, false), .001f)
        }
    }
    @Test fun inactiveAndWorkStatesIgnoreAudioAndAreDistinct() {
        for (state in listOf(LyraVisualState.Idle, LyraVisualState.Silent, LyraVisualState.Thinking, LyraVisualState.Ready)) {
            for (i in 0 until LyraBarPolicy.count)
                assertEquals(LyraBarPolicy.height(state, i, 0f),
                    LyraBarPolicy.height(state, i, 1f), .001f)
        }
        assertTrue(LyraBarPolicy.height(LyraVisualState.Idle, 3, 0f) >
            LyraBarPolicy.height(LyraVisualState.Silent, 3, 0f))
        assertFalse(LyraMotionPolicy.active(LyraVisualState.Ready))
        assertTrue(LyraBarPolicy.height(LyraVisualState.Thinking, 3, 0f, preparing = true) >
            LyraBarPolicy.height(LyraVisualState.Thinking, 3, 0f))
    }
    @Test fun crystalDistinctSearchContextGenerationAndRealPlayback() {
        assertEquals(LyraVisualState.Searching,
            LyraActivityPolicy.visual(false, false, false, true, true, false, false))
        assertEquals(LyraVisualState.Thinking,
            LyraActivityPolicy.visual(false, false, false, true, false, true, false))
        assertEquals(LyraVisualState.Generating,
            LyraActivityPolicy.visual(false, false, false, true, false, true, false, generating = true))
        assertEquals(LyraVisualState.Speaking,
            LyraActivityPolicy.visual(false, false, true, true, true, true, true, generating = true))
        assertEquals(LyraVisualState.Listening,
            LyraActivityPolicy.visual(true, false, true, true, true, true, true, generating = true))
    }

    @Test fun feedbackIsFiniteAndDoesNotSupplantLiveVoiceOrCapture() {
        for (terminal in listOf(LyraVisualState.Confirmed, LyraVisualState.Finished, LyraVisualState.Error)) {
            assertFalse(LyraMotionPolicy.active(terminal))
            assertEquals(terminal, LyraActivityPolicy.visual(false, false, false, true, false, false, false,
                feedback = terminal))
            assertEquals(LyraVisualState.Speaking,
                LyraActivityPolicy.visual(false, false, true, true, false, false, false, feedback = terminal))
            assertEquals(LyraVisualState.Thinking,
                LyraActivityPolicy.visual(true, true, false, true, false, false, false, feedback = terminal))
        }
    }

    @Test fun sharedFeedbackExpiryCannotClearNewerRequestOrRepeatOldCompletion() {
        val state = LyraCrystalFeedbackState()
        state.show(LyraVisualState.Confirmed, 100L)
        val first = requireNotNull(state.state.value)
        state.show(LyraVisualState.Error, 300L)
        state.expire(first.sequence, 1100L)
        assertEquals(LyraVisualState.Error, state.current(1100L))
        assertNull(state.current(2100L))
        state.complete(12L, 2100L)
        val completed = state.state.value
        state.complete(12L, 2200L)
        state.complete(11L, 2300L)
        assertEquals(completed, state.state.value)
        assertEquals(LyraVisualState.Finished, state.current(3099L))
        state.expire(requireNotNull(completed).sequence, 3100L)
        assertNull(state.state.value)
    }

    @Test fun speechObservationRespectsSevereThermalStatus() {
        assertFalse(LyraGlowPolicy.mayObserve(true, true, false, true, 1f, severe = true))
        assertTrue(LyraGlowPolicy.mayObserve(true, true, false, true, 1f, severe = false))
        assertEquals(0f, LyraGlowPolicy.glowAlpha(null), .001f)
        assertEquals(0f, LyraGlowPolicy.glowAlpha(0f), .001f)
    }
}

