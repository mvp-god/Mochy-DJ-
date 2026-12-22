package com.mochyy.mochymusic.ui.screens.setup.hiqore

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.AppSwitch
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.QoreMotionSpec
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreMotionActive
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.ui.theme.qorePressFeedback
import com.mochyy.mochymusic.ui.theme.qoreSpecTween
import com.mochyy.mochymusic.ui.theme.rememberQoreSignatureTokens

/**
 * Integration callbacks bridging the isolated HiQore 3.4.4 onboarding UI with existing
 * repository authentication, import, audio profile, and visual preference mechanisms.
 * Never introduces mock authentication or synthetic servers.
 */
data class QoreOnboardingCallbacks(
    val onOpenExistingAccountAuth: () -> Unit,
    val onOpenLibraryImport: () -> Unit,
    val onSelectAudioProfile: (String) -> Unit,
    val onSelectVisualMode: (String) -> Unit,
    val onSelectVisualProfile: (String) -> Unit,
    val onFinishToHome: (tutorialRequested: Boolean) -> Unit,
)

@Composable
fun QoreOnboardingFlow(
    callbacks: QoreOnboardingCallbacks,
    modifier: Modifier = Modifier,
    initialState: QoreOnboardingState = QoreOnboardingState(),
) {
    var state by remember { mutableStateOf(initialState) }
    val tokens = rememberQoreSignatureTokens()
    val motionActive = qoreMotionActive()

    BackHandler(enabled = state.canGoBack) {
        state = QoreOnboardingPolicy.back(state)
    }

    if (state.currentStep == QoreOnboardingStep.WELCOME) {
        QoreSignatureWelcome(
            isHiding = false,
            onNext = { state = QoreOnboardingPolicy.next(state) },
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.heroGradient())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // Progress header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(
                    R.string.hiqore_onb_step_indicator,
                    state.currentStep.stepNumber,
                    state.totalSteps,
                ),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.accent,
            )
            if (state.currentStep.skippable) {
                Text(
                    text = stringResource(R.string.hiqore_onb_skip),
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = tokens.textSecondary,
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            state = QoreOnboardingPolicy.skip(state)
                        }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(tokens.borderSubtle, RoundedCornerShape(2.dp)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(state.progressFraction)
                    .height(4.dp)
                    .background(tokens.primary, RoundedCornerShape(2.dp)),
            )
        }

        Spacer(Modifier.height(20.dp))

        AnimatedContent(
            targetState = state.currentStep,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                if (!motionActive) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val forward = targetState.ordinal >= this.initialState.ordinal
                    val enterSpec = qoreSpecTween<Float>(QoreMotionSpec.ScreenTransitionMs)
                    val slideSpec = qoreSpecTween<androidx.compose.ui.unit.IntOffset>(QoreMotionSpec.ScreenTransitionMs)
                    (fadeIn(enterSpec) + slideInHorizontally(slideSpec) { if (forward) it / 6 else -it / 6 }) togetherWith
                        (fadeOut(enterSpec) + slideOutHorizontally(slideSpec) { if (forward) -it / 6 else it / 6 })
                }
            },
            label = "qoreOnboardingStep",
        ) { step ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (step) {
                    QoreOnboardingStep.WELCOME -> Unit

                    QoreOnboardingStep.TERMS_PRIVACY -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_terms_title),
                            subtitle = stringResource(R.string.hiqore_onb_terms_subtitle),
                        )
                        GlassStepCard {
                            Text(
                                text = stringResource(R.string.hiqore_onb_terms_body),
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = tokens.textSecondary,
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.hiqore_onb_terms_accept),
                                    fontFamily = InterFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = tokens.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                AppSwitch(
                                    checked = state.termsAccepted,
                                    onCheckedChange = { state = state.copy(termsAccepted = it) },
                                )
                            }
                        }
                    }

                    QoreOnboardingStep.ACCOUNT_ACCESS -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_account_title),
                            subtitle = stringResource(R.string.hiqore_onb_account_subtitle),
                        )
                        GlassStepCard {
                            Text(
                                text = stringResource(R.string.hiqore_onb_account_desc),
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = tokens.textSecondary,
                            )
                            Spacer(Modifier.height(14.dp))
                            ActionWellButton(
                                label = stringResource(R.string.hiqore_onb_account_cta),
                                onClick = {
                                    callbacks.onOpenExistingAccountAuth()
                                    state = state.copy(accountLinked = true)
                                },
                            )
                        }
                    }

                    QoreOnboardingStep.LIBRARY_IMPORT -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_import_title),
                            subtitle = stringResource(R.string.hiqore_onb_import_subtitle),
                        )
                        GlassStepCard {
                            Text(
                                text = stringResource(R.string.hiqore_onb_import_desc),
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = tokens.textSecondary,
                            )
                            Spacer(Modifier.height(14.dp))
                            ActionWellButton(
                                label = stringResource(R.string.hiqore_onb_import_cta),
                                onClick = {
                                    callbacks.onOpenLibraryImport()
                                    state = state.copy(libraryImported = true)
                                },
                            )
                        }
                    }

                    QoreOnboardingStep.AUDIO_QUALITY -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_audio_title),
                            subtitle = stringResource(R.string.hiqore_onb_audio_subtitle),
                        )
                        val audioOptions = listOf(
                            "pure" to R.string.hiqore_onb_audio_pure,
                            "balanced" to R.string.hiqore_onb_audio_balanced,
                            "immersive" to R.string.hiqore_onb_audio_immersive,
                            "energy" to R.string.hiqore_onb_audio_energy,
                        )
                        GlassStepCard {
                            audioOptions.forEach { (id, labelRes) ->
                                OptionRow(
                                    label = stringResource(labelRes),
                                    selected = state.selectedAudioProfile == id,
                                    onClick = {
                                        state = state.copy(selectedAudioProfile = id)
                                        callbacks.onSelectAudioProfile(id)
                                    },
                                )
                            }
                        }
                    }

                    QoreOnboardingStep.VISUAL_PERSONALIZATION -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_visual_title),
                            subtitle = stringResource(R.string.hiqore_onb_visual_subtitle),
                        )
                        val visualModes = listOf(
                            "original" to R.string.hiqore_mode_original,
                            "dynamic" to R.string.hiqore_mode_dynamic,
                            "amoled" to R.string.hiqore_mode_amoled,
                        )
                        GlassStepCard {
                            visualModes.forEach { (id, labelRes) ->
                                OptionRow(
                                    label = stringResource(labelRes),
                                    selected = state.selectedVisualMode == id,
                                    onClick = {
                                        state = state.copy(selectedVisualMode = id)
                                        callbacks.onSelectVisualMode(id)
                                    },
                                )
                            }
                        }
                    }

                    QoreOnboardingStep.LYRA_INTRO -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_lyra_title),
                            subtitle = stringResource(R.string.hiqore_onb_lyra_subtitle),
                        )
                        QoreLyraIntroCard()
                    }

                    QoreOnboardingStep.COMPLETION -> {
                        StepHeading(
                            title = stringResource(R.string.hiqore_onb_done_title),
                            subtitle = stringResource(R.string.hiqore_onb_done_subtitle),
                        )
                        GlassStepCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.hiqore_onb_optional_tutorial),
                                    fontFamily = InterFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = tokens.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                AppSwitch(
                                    checked = state.tutorialEnabled,
                                    onCheckedChange = { state = state.copy(tutorialEnabled = it) },
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Bottom navigation bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.canGoBack) {
                val backInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(0.42f)
                        .height(52.dp)
                        .qorePressFeedback(backInteraction)
                        .qoreGlassSurface(shape = RoundedCornerShape(26.dp), fallback = tokens.surface, area = QoreGlassArea.Cards)
                        .clickable(
                            interactionSource = backInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = { state = QoreOnboardingPolicy.back(state) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.hiqore_onb_back),
                        fontFamily = InterFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = tokens.textPrimary,
                    )
                }
            }

            val nextInteraction = remember { MutableInteractionSource() }
            val isLast = state.currentStep == QoreOnboardingStep.COMPLETION
            Box(
                modifier = Modifier
                    .weight(if (state.canGoBack) 0.58f else 1f)
                    .height(52.dp)
                    .qorePressFeedback(nextInteraction)
                    .qoreGlassSurface(
                        shape = RoundedCornerShape(26.dp),
                        fallback = if (state.canContinue) tokens.primary else tokens.surface,
                        area = QoreGlassArea.Cards,
                    )
                    .clickable(
                        enabled = state.canContinue,
                        interactionSource = nextInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            if (isLast) {
                                callbacks.onFinishToHome(state.tutorialEnabled)
                            } else {
                                state = QoreOnboardingPolicy.next(state)
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (isLast) R.string.hiqore_onb_finish_cta else R.string.hiqore_onb_next,
                    ),
                    fontFamily = InterFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.canContinue) Color(0xFF06160E) else tokens.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun StepHeading(title: String, subtitle: String) {
    val tokens = rememberQoreSignatureTokens()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontFamily = InterFontFamily,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary,
        )
        Text(
            text = subtitle,
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = tokens.textSecondary,
        )
    }
}

@Composable
private fun GlassStepCard(content: @Composable () -> Unit) {
    val tokens = rememberQoreSignatureTokens()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .qoreGlassSurface(shape = RoundedCornerShape(24.dp), fallback = tokens.surface, area = QoreGlassArea.Cards)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val tokens = rememberQoreSignatureTokens()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .qoreNestedGlassWell(shape = RoundedCornerShape(16.dp), fallback = tokens.surface, selected = selected)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontFamily = InterFontFamily,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) tokens.accent else tokens.textPrimary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (selected) "●" else "○",
            fontSize = 14.sp,
            color = if (selected) tokens.accent else tokens.textSecondary,
        )
    }
}

@Composable
private fun ActionWellButton(label: String, onClick: () -> Unit) {
    val tokens = rememberQoreSignatureTokens()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .qoreNestedGlassWell(shape = RoundedCornerShape(16.dp), fallback = tokens.surface, selected = true)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = tokens.accent,
        )
    }
}
