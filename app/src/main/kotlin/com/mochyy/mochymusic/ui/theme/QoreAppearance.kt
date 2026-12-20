package com.mochyy.mochymusic.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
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
internal val QoreGlassEnabledKey = booleanPreferencesKey("hiqore_glass_enabled")
internal val QoreGlassOpacityKey = floatPreferencesKey("hiqore_glass_opacity")
internal val QoreGlassEdgeKey = floatPreferencesKey("hiqore_glass_edge")
internal val QoreGlassBlurKey = booleanPreferencesKey("hiqore_glass_blur")
internal val QoreMotionSpeedKey = floatPreferencesKey("hiqore_motion_speed")

internal fun qoreUnit(value: Float, fallback: Float = .5f): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else fallback

@Immutable
data class QoreAppearance(
    val mode: String = "original",
    val profile: String = "balanced",
    val global: Boolean = true,
    val intensity: Float = 0.68f,
    val shade: Float = 0.32f,
    val motion: Boolean = true,
    val glassEnabled: Boolean = true,
    val glassOpacity: Float = .5f,
    val glassEdge: Float = .5f,
    val glassBlur: Boolean = true,
    val motionSpeed: Float = .5f,
) {
    val economy: Boolean get() = profile == "economy"
    val immersive: Boolean get() = profile == "immersive"
}

/** Apply transient power/thermal limits to visual effects only, never write saved preferences. */
internal object QoreVisualBudgetPolicy {
    fun effective(
        appearance: QoreAppearance,
        saver: Boolean,
        thermal: Int,
        highVisualCapability: Boolean = false,
    ): QoreAppearance = when {
        saver || thermal >= 3 -> appearance.copy(profile = "economy")
        appearance.profile == "auto" -> appearance.copy(
            profile = if (highVisualCapability && thermal == 0) "immersive" else "balanced"
        )
        thermal >= 2 && appearance.immersive -> appearance.copy(profile = "balanced")
        else -> appearance
    }
}

val LocalQoreAppearance = compositionLocalOf { QoreAppearance() }
internal val LocalQoreArtworkSeed = compositionLocalOf { Color(0xFF337C48) }

@Composable
fun rememberQoreAppearance(): QoreAppearance {
    val (mode) = rememberPreference(QoreModeKey, "original")
    val (profile) = rememberPreference(QoreProfileKey, "balanced")
    val (global) = rememberPreference(QoreGlobalKey, true)
    val (intensity) = rememberPreference(QoreIntensityKey, 0.68f)
    val (shade) = rememberPreference(QoreShadeKey, 0.32f)
    val (motion) = rememberPreference(QoreMotionKey, true)
    val (glassEnabled) = rememberPreference(QoreGlassEnabledKey, true)
    val (glassOpacity) = rememberPreference(QoreGlassOpacityKey, .5f)
    val (glassEdge) = rememberPreference(QoreGlassEdgeKey, .5f)
    val (glassBlur) = rememberPreference(QoreGlassBlurKey, true)
    val (speed) = rememberPreference(QoreMotionSpeedKey, .5f)
    return QoreAppearance(mode, profile, global, qoreUnit(intensity, .68f),
        qoreUnit(shade, .32f), motion, glassEnabled, qoreUnit(glassOpacity),
        qoreUnit(glassEdge), glassBlur, qoreUnit(speed))
}

internal data class QoreColors(val surface: Color, val glow: Color, val accent: Color, val gold: Color)
internal fun QoreAppearance.colors(seed: Color): QoreColors = when (mode) {
    "dynamic" -> ArtworkPalette.from(seed).let {
        QoreColors(it.surface, it.container, it.accent, Color(0xFFE9BE50))
    }
    "amoled" -> QoreColors(Color.Black, Color.Black, Color(0xFFB7F322), Color(0xFFE9BE50))
    "cinema" -> QoreColors(Color(0xFF0A111B), Color(0xFF234B47), Color(0xFF9DE7B2), Color(0xFFE9BE50))
    else -> QoreColors(Color(0xFF0B2923), Color(0xFF337C48), Color(0xFFB7F322), Color(0xFFE9BE50))
}

private class QoreRibbonGeometry {
    private val path = Path()
    private var width = Float.NaN
    private var height = Float.NaN

    fun at(w: Float, h: Float): Path {
        if (width != w || height != h) {
            width = w
            height = h
            path.reset()
            path.moveTo(-w * 0.25f, h * 0.46f)
            path.cubicTo(w * 0.34f, h * 0.12f, w * 0.65f, h * 0.82f, w * 1.17f, h * 0.30f)
            path.lineTo(w * 1.17f, h * 0.43f)
            path.cubicTo(w * 0.66f, h * 0.91f, w * 0.32f, h * 0.25f, -w * 0.25f, h * 0.60f)
            path.close()
        }
        return path
    }
}

/** Cached native brushes. No per-frame video sampling, shader, or decorative animation loop. */
@Composable
fun QoreAmbientBackdrop(modifier: Modifier = Modifier, player: Boolean = false) {
    val appearance = LocalQoreAppearance.current
    if ((!appearance.global && !player) || ActiveSkin.appBackground != null || ActiveSkin.theme != null) return
    if (appearance.mode == "amoled") {
        Box(modifier.background(Color.Black))
        return
    }
    val seed = if (appearance.mode == "dynamic") LocalQoreArtworkSeed.current else Color.Unspecified
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val animate = qoreMotionActive(respectGlobal = false) && appearance.mode != "amoled"
    val millis = QoreMotionPolicy.colorMillis(appearance)
    val surface by animateColorAsState(tones.surface, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreSurface")
    val glow by animateColorAsState(tones.glow, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreGlow")
    val accent by animateColorAsState(tones.accent, if (animate) tween(millis, easing = FastOutSlowInEasing) else snap(), label = "qoreAccent")
    val ribbonGeometry = remember { QoreRibbonGeometry() }
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val amount = appearance.intensity
        val shaded = lerp(surface, Color.Black, appearance.shade * 0.72f)
        val gradient = Brush.linearGradient(
            colors = listOf(lerp(shaded, glow, amount * 0.54f), shaded, Color.Black),
            start = Offset.Zero, end = Offset(w * 0.75f, h)
        )
        val ribbon = if (!appearance.economy) ribbonGeometry.at(w, h) else null
        val ribbonBrush = if (ribbon != null) Brush.linearGradient(
            listOf(Color.Transparent, accent.copy(alpha = amount * 0.045f), tones.gold.copy(alpha = amount * 0.035f), Color.Transparent),
            start = Offset.Zero, end = Offset(w, h * 0.7f)
        ) else null
        val halo = if (appearance.immersive) Brush.radialGradient(
            listOf(glow.copy(alpha = amount * 0.50f), Color.Transparent),
            center = Offset(w * 0.86f, h * 0.15f), radius = (w * 0.88f).coerceAtLeast(1f)
        ) else null
        onDrawBehind {
            drawRect(gradient)
            if (ribbon != null && ribbonBrush != null) drawPath(ribbon, ribbonBrush)
            if (halo != null) drawRect(halo)
        }
    })
}
