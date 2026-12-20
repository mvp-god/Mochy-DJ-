package com.mochyy.mochymusic.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import kotlin.math.roundToInt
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

    fun durationMillis(appearance: QoreAppearance, requestedMillis: Int, native: Boolean = true): Int {
        if (!native) return requestedMillis.coerceAtLeast(0)
        if (appearance.economy || !appearance.motion) return 0
        val speed = qoreUnit(appearance.motionSpeed)
        return (requestedMillis.coerceAtLeast(0) * (1.4f - .8f * speed)).roundToInt()
    }

    fun colorMillis(appearance: QoreAppearance): Int =
        durationMillis(appearance, if (appearance.immersive) 560 else 360)

    fun nativeScope(appearance: QoreAppearance, thirdPartyLook: Boolean): Boolean =
        appearance.global && !thirdPartyLook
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
fun <T> qoreTransition(durationMillis: Int): FiniteAnimationSpec<T> {
    val appearance = LocalQoreAppearance.current
    val native = QoreMotionPolicy.nativeScope(appearance,
        ActiveSkin.theme != null || ActiveSkin.bar != null || ActiveSkin.glass != null)
    return if (qoreMotionActive()) {
        val duration = QoreMotionPolicy.durationMillis(appearance, durationMillis, native)
        if (duration > 0) tween(duration, easing = FastOutSlowInEasing) else snap()
    } else snap()
}
