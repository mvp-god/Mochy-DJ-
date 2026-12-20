package com.mochyy.mochymusic.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.utils.rememberPreference

internal val QoreModeKey = stringPreferencesKey("hiqore_ambient_mode")
internal val QoreProfileKey = stringPreferencesKey("hiqore_visual_profile")
internal val QoreGlobalKey = booleanPreferencesKey("hiqore_ambient_global")
internal val QoreIntensityKey = floatPreferencesKey("hiqore_ambient_intensity")
internal val QoreShadeKey = floatPreferencesKey("hiqore_ambient_shade")
internal val QoreMotionKey = booleanPreferencesKey("hiqore_ambient_motion")

@Immutable
data class QoreAppearance(
    val mode: String = "original",
    val profile: String = "balanced",
    val global: Boolean = true,
    val intensity: Float = 0.68f,
    val shade: Float = 0.32f,
    val motion: Boolean = true,
) {
    val economy: Boolean get() = profile == "economy"
    val immersive: Boolean get() = profile == "immersive"
}

val LocalQoreAppearance = staticCompositionLocalOf { QoreAppearance() }
internal val LocalQoreArtworkSeed = staticCompositionLocalOf { Color(0xFF307D3E) }

@Composable
fun rememberQoreAppearance(): QoreAppearance {
    val (mode) = rememberPreference(QoreModeKey, "original")
    val (profile) = rememberPreference(QoreProfileKey, "balanced")
    val (global) = rememberPreference(QoreGlobalKey, true)
    val (intensity) = rememberPreference(QoreIntensityKey, 0.68f)
    val (shade) = rememberPreference(QoreShadeKey, 0.32f)
    val (motion) = rememberPreference(QoreMotionKey, true)
    return QoreAppearance(mode, profile, global, if (intensity.isFinite()) intensity.coerceIn(0f, 1f) else 0.68f,
        if (shade.isFinite()) shade.coerceIn(0f, 1f) else 0.32f, motion)
}

internal data class QoreColors(val surface: Color, val glow: Color, val accent: Color, val gold: Color)
internal fun QoreAppearance.colors(seed: Color): QoreColors = when (mode) {
    "dynamic" -> ArtworkPalette.from(seed).let {
        QoreColors(it.surface, it.container, it.accent, Color(0xFFE6BD4E))
    }
    "amoled" -> QoreColors(Color.Black, Color.Black, Color(0xFFAAFA00), Color(0xFFE6BD4E))
    "cinema" -> QoreColors(Color(0xFF0A111B), Color(0xFF234B47), Color(0xFF9DE7B2), Color(0xFFE6BD4E))
    else -> QoreColors(Color(0xFF081C17), Color(0xFF174F39), Color(0xFFAAFA00), Color(0xFFE6BD4E))
}

/** Cached native brushes. No per-frame video sampling, shader, or decorative animation loop. */
@Composable
fun QoreAmbientBackdrop(modifier: Modifier = Modifier, player: Boolean = false) {
    val appearance = LocalQoreAppearance.current
    if ((!appearance.global && !player) || ActiveSkin.appBackground != null || ActiveSkin.theme != null) return
    val seed = LocalQoreArtworkSeed.current
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val animate = qoreMotionActive(respectGlobal = false) && appearance.mode != "amoled"
    val millis = QoreMotionPolicy.colorMillis(appearance)
    val surface by animateColorAsState(tones.surface, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreSurface")
    val glow by animateColorAsState(tones.glow, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreGlow")
    val accent by animateColorAsState(tones.accent, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreAccent")
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val amount = appearance.intensity
        val shaded = lerp(surface, Color.Black, appearance.shade * 0.72f)
        val gradient = Brush.linearGradient(
            colors = listOf(lerp(shaded, glow, amount * 0.54f), shaded, Color.Black),
            start = Offset.Zero, end = Offset(w * 0.75f, h)
        )
        val ribbon = Path().apply {
            moveTo(-w * 0.25f, h * 0.46f)
            cubicTo(w * 0.34f, h * 0.12f, w * 0.65f, h * 0.82f, w * 1.17f, h * 0.30f)
            lineTo(w * 1.17f, h * 0.43f)
            cubicTo(w * 0.66f, h * 0.91f, w * 0.32f, h * 0.25f, -w * 0.25f, h * 0.60f)
            close()
        }
        val ribbonBrush = Brush.linearGradient(
            listOf(Color.Transparent, accent.copy(alpha = amount * 0.045f), tones.gold.copy(alpha = amount * 0.035f), Color.Transparent),
            start = Offset.Zero, end = Offset(w, h * 0.7f)
        )
        val halo = Brush.radialGradient(
            listOf(glow.copy(alpha = amount * 0.50f), Color.Transparent),
            center = Offset(w * 0.86f, h * 0.15f), radius = (w * 0.88f).coerceAtLeast(1f)
        )
        onDrawBehind {
            if (appearance.mode == "amoled") {
                drawRect(Color.Black)
            } else {
                drawRect(gradient)
                if (!appearance.economy) drawPath(ribbon, ribbonBrush)
                if (appearance.immersive) drawRect(halo)
            }
        }
    })
}
