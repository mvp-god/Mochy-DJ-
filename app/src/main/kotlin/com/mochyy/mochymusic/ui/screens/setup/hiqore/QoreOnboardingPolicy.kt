package com.mochyy.mochymusic.ui.screens.setup.hiqore

import androidx.compose.runtime.Immutable

/**
 * Eight-screen onboarding sequence for HiQore Music 3.4.4.
 *
 * Navigation is flexible: optional steps (account access, library import, audio quality,
 * visual personalization, Lyra intro) can be skipped without blocking entry to Home, and
 * existing users who already completed setup are never forced back into onboarding.
 */
enum class QoreOnboardingStep(val stepNumber: Int, val skippable: Boolean) {
    WELCOME(1, skippable = false),
    TERMS_PRIVACY(2, skippable = false),
    ACCOUNT_ACCESS(3, skippable = true),
    LIBRARY_IMPORT(4, skippable = true),
    AUDIO_QUALITY(5, skippable = true),
    VISUAL_PERSONALIZATION(6, skippable = true),
    LYRA_INTRO(7, skippable = true),
    COMPLETION(8, skippable = false),
}

@Immutable
data class QoreOnboardingState(
    val currentStep: QoreOnboardingStep = QoreOnboardingStep.WELCOME,
    val termsAccepted: Boolean = false,
    val tutorialEnabled: Boolean = false,
    val selectedAudioProfile: String = "balanced",
    val selectedVisualMode: String = "original",
    val selectedVisualProfile: String = "balanced",
    val accountLinked: Boolean = false,
    val libraryImported: Boolean = false,
    val history: List<QoreOnboardingStep> = listOf(QoreOnboardingStep.WELCOME),
) {
    val totalSteps: Int get() = QoreOnboardingStep.entries.size
    val progressFraction: Float get() = currentStep.stepNumber.toFloat() / totalSteps.toFloat()
    val canGoBack: Boolean get() = history.size > 1 && currentStep != QoreOnboardingStep.COMPLETION
    val canContinue: Boolean
        get() = when (currentStep) {
            QoreOnboardingStep.TERMS_PRIVACY -> termsAccepted
            else -> true
        }
}

internal object QoreOnboardingPolicy {
    /**
     * Existing users (setupCompleted == true) must never be forced through onboarding again
     * unless they explicitly re-launch the experience from settings.
     */
    fun shouldShowOnboarding(
        setupCompleted: Boolean,
        explicitReplayRequested: Boolean = false,
    ): Boolean = !setupCompleted || explicitReplayRequested

    fun next(state: QoreOnboardingState): QoreOnboardingState {
        if (!state.canContinue) return state
        val entries = QoreOnboardingStep.entries
        val nextIndex = (state.currentStep.ordinal + 1).coerceAtMost(entries.lastIndex)
        val nextStep = entries[nextIndex]
        if (nextStep == state.currentStep) return state
        return state.copy(
            currentStep = nextStep,
            history = state.history + nextStep,
        )
    }

    fun skip(state: QoreOnboardingState): QoreOnboardingState {
        if (!state.currentStep.skippable) return state
        return next(state)
    }

    fun back(state: QoreOnboardingState): QoreOnboardingState {
        if (!state.canGoBack) return state
        val trimmed = state.history.dropLast(1)
        return state.copy(
            currentStep = trimmed.last(),
            history = trimmed,
        )
    }

    fun jumpTo(state: QoreOnboardingState, target: QoreOnboardingStep): QoreOnboardingState {
        if (target.ordinal > QoreOnboardingStep.TERMS_PRIVACY.ordinal && !state.termsAccepted) {
            return state
        }
        if (target == state.currentStep) return state
        return state.copy(
            currentStep = target,
            history = state.history + target,
        )
    }
}
