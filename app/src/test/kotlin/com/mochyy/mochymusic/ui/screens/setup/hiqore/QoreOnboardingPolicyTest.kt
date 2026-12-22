package com.mochyy.mochymusic.ui.screens.setup.hiqore

import org.junit.Assert.*
import org.junit.Test

class QoreOnboardingPolicyTest {

    @Test fun existingUsersAreNeverForcedIntoOnboarding() {
        assertFalse(QoreOnboardingPolicy.shouldShowOnboarding(setupCompleted = true))
        assertTrue(QoreOnboardingPolicy.shouldShowOnboarding(setupCompleted = false))
        assertTrue(
            QoreOnboardingPolicy.shouldShowOnboarding(
                setupCompleted = true,
                explicitReplayRequested = true,
            )
        )
    }

    @Test fun onboardingHasExactlyEightOrderedScreens() {
        val steps = QoreOnboardingStep.entries
        assertEquals(8, steps.size)
        assertEquals(QoreOnboardingStep.WELCOME, steps[0])
        assertEquals(QoreOnboardingStep.TERMS_PRIVACY, steps[1])
        assertEquals(QoreOnboardingStep.ACCOUNT_ACCESS, steps[2])
        assertEquals(QoreOnboardingStep.LIBRARY_IMPORT, steps[3])
        assertEquals(QoreOnboardingStep.AUDIO_QUALITY, steps[4])
        assertEquals(QoreOnboardingStep.VISUAL_PERSONALIZATION, steps[5])
        assertEquals(QoreOnboardingStep.LYRA_INTRO, steps[6])
        assertEquals(QoreOnboardingStep.COMPLETION, steps[7])
    }

    @Test fun termsStepBlocksContinuationUntilAccepted() {
        var state = QoreOnboardingPolicy.next(QoreOnboardingState())
        assertEquals(QoreOnboardingStep.TERMS_PRIVACY, state.currentStep)
        assertFalse(state.canContinue)
        assertEquals(QoreOnboardingStep.TERMS_PRIVACY, QoreOnboardingPolicy.next(state).currentStep)
        assertEquals(QoreOnboardingStep.TERMS_PRIVACY, QoreOnboardingPolicy.skip(state).currentStep)

        state = state.copy(termsAccepted = true)
        assertTrue(state.canContinue)
        assertEquals(QoreOnboardingStep.ACCOUNT_ACCESS, QoreOnboardingPolicy.next(state).currentStep)
    }

    @Test fun optionalStepsAreSkippableAndBackNavigatesHistory() {
        var state = QoreOnboardingState(
            currentStep = QoreOnboardingStep.ACCOUNT_ACCESS,
            termsAccepted = true,
            history = listOf(
                QoreOnboardingStep.WELCOME,
                QoreOnboardingStep.TERMS_PRIVACY,
                QoreOnboardingStep.ACCOUNT_ACCESS,
            ),
        )
        state = QoreOnboardingPolicy.skip(state)
        assertEquals(QoreOnboardingStep.LIBRARY_IMPORT, state.currentStep)
        state = QoreOnboardingPolicy.skip(state)
        assertEquals(QoreOnboardingStep.AUDIO_QUALITY, state.currentStep)
        state = QoreOnboardingPolicy.back(state)
        assertEquals(QoreOnboardingStep.LIBRARY_IMPORT, state.currentStep)
    }

    @Test fun tutorialDefaultsToOptionalAndCanReachCompletion() {
        var state = QoreOnboardingState()
        assertFalse(state.tutorialEnabled)
        state = QoreOnboardingPolicy.next(state).copy(termsAccepted = true)
        repeat(6) { state = QoreOnboardingPolicy.next(state) }
        assertEquals(QoreOnboardingStep.COMPLETION, state.currentStep)
        assertEquals(1f, state.progressFraction, 0.001f)
        assertFalse(state.canGoBack)
    }
}
