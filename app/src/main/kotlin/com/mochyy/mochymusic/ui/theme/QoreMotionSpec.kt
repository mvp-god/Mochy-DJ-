package com.mochyy.mochymusic.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

enum class QoreMotionTier {
    FULL,
    REDUCED,
    STATIC,
}

@Immutable
data class QoreMotionBudget(
    val tier: QoreMotionTier,
    val enterDurationMs: Int,
    val exitDurationMs: Int,
    val waveCycleMs: Int,
    val allowAmbientPulse: Boolean,
)

/**
 * Política de animaciones de HiQore Music 3.4.4.
 * Respeta las preferencias de movimiento, modo ahorro de energía y estado térmico real.
 */
object QoreMotionSpec {
    const val ScreenTransitionMs = 300
    const val ButtonFeedbackMs = 120

    val SignatureEasing: Easing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val CrispEasing: Easing = FastOutSlowInEasing

    fun resolveTier(
        motionEnabled: Boolean,
        powerSaver: Boolean,
        thermalStatus: Int,
        highVisualCapability: Boolean = true,
    ): QoreMotionTier = when {
        !motionEnabled || powerSaver || thermalStatus >= 3 -> QoreMotionTier.STATIC
        thermalStatus >= 2 || !highVisualCapability -> QoreMotionTier.REDUCED
        else -> QoreMotionTier.FULL
    }

    fun budgetFor(
        motionEnabled: Boolean,
        powerSaver: Boolean,
        thermalStatus: Int,
        highVisualCapability: Boolean = true,
    ): QoreMotionBudget = when (resolveTier(motionEnabled, powerSaver, thermalStatus, highVisualCapability)) {
        QoreMotionTier.FULL -> QoreMotionBudget(
            tier = QoreMotionTier.FULL,
            enterDurationMs = 420,
            exitDurationMs = 240,
            waveCycleMs = 2_800,
            allowAmbientPulse = true,
        )
        QoreMotionTier.REDUCED -> QoreMotionBudget(
            tier = QoreMotionTier.REDUCED,
            enterDurationMs = 220,
            exitDurationMs = 140,
            waveCycleMs = 4_200,
            allowAmbientPulse = false,
        )
        QoreMotionTier.STATIC -> QoreMotionBudget(
            tier = QoreMotionTier.STATIC,
            enterDurationMs = 0,
            exitDurationMs = 0,
            waveCycleMs = 0,
            allowAmbientPulse = false,
        )
    }
}

fun <T> qoreSpecTween(durationMs: Int): FiniteAnimationSpec<T> =
    if (durationMs <= 0) snap() else tween(durationMs, easing = QoreMotionSpec.SignatureEasing)

@Composable
fun Modifier.qorePressFeedback(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val budget = rememberQoreMotionBudget()
    val scale by animateFloatAsState(
        targetValue = if (pressed && budget.tier != QoreMotionTier.STATIC) 0.97f else 1f,
        animationSpec = if (budget.tier == QoreMotionTier.STATIC) snap() else tween(QoreMotionSpec.ButtonFeedbackMs, easing = QoreMotionSpec.SignatureEasing),
        label = "qorePressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Corrección C01: lee el estado térmico y energético real desde [LocalQoreThermalState]
 * provisto por MainActivity (nunca valores fijos false/0).
 */
@Composable
fun rememberQoreMotionBudget(): QoreMotionBudget {
    val motionEnabled = qoreMotionActive()
    val thermal = LocalQoreThermalState.current
    return remember(motionEnabled, thermal) {
        QoreMotionSpec.budgetFor(
            motionEnabled = motionEnabled,
            powerSaver = thermal.powerSaver,
            thermalStatus = thermal.thermalStatus,
            highVisualCapability = thermal.highVisualCapability,
        )
    }
}
