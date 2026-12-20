package com.mochyy.mochymusic.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.utils.AppMotion

/** Qore's event-driven motion budget. Existing player/Look transitions keep their own physics. */
internal object QoreMotionPolicy {
    fun allowed(
        appearance: QoreAppearance,
        appEnabled: Boolean,
        systemScale: Float,
        respectsGlobal: Boolean = true,
        thirdPartyLook: Boolean = false,
    ): Boolean = appEnabled && systemScale.isFinite() && systemScale > 0f &&
        ((respectsGlobal && (!appearance.global || thirdPartyLook)) ||
            (appearance.motion && !appearance.economy))

    fun colorMillis(appearance: QoreAppearance): Int = when {
        appearance.economy -> 0
        appearance.immersive -> 680
        else -> 440
    }
}

/** Use for native Qore components; Android's own animation speed is applied by the recomposer. */
@Composable
fun qoreMotionActive(respectGlobal: Boolean = true): Boolean = QoreMotionPolicy.allowed(
    LocalQoreAppearance.current,
    AppMotion.enabled,
    AppMotion.durationScale.scaleFactor,
    respectsGlobal = respectGlobal,
    thirdPartyLook = ActiveSkin.theme != null || ActiveSkin.bar != null || ActiveSkin.glass != null,
)

@Composable
fun <T> qoreTransition(durationMillis: Int): FiniteAnimationSpec<T> =
    if (qoreMotionActive()) tween(durationMillis, easing = FastOutSlowInEasing) else snap()
