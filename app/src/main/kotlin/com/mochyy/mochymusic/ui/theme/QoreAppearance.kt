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
// Independent wave controls: do not silently change the player's existing intensity
// or the timing of navigation/Lyra animations.
internal val QoreAmbientWavesKey = booleanPreferencesKey("hiqore_ambient_waves")
internal val QoreAmbientWaveIntensityKey = floatPreferencesKey("hiqore_ambient_wave_intensity")
// Legacy hiqore_ambient_wave_speed is deliberately ignored: Aqua no longer moves.
internal val QoreAmbientThermalKey = booleanPreferencesKey("hiqore_ambient_thermal_early")
internal const val QoreDefaultWaveIntensity = 1f
internal val QoreGlassEnabledKey = booleanPreferencesKey("hiqore_glass_enabled")
internal val QoreGlassOpacityKey = floatPreferencesKey("hiqore_glass_opacity")
internal val QoreGlassTintKey = floatPreferencesKey("hiqore_glass_tint")
internal const val QoreDefaultGlassTint = 0.35f
internal val QoreGlassEdgeKey = floatPreferencesKey("hiqore_glass_edge")
internal val QoreGlassBlurKey = booleanPreferencesKey("hiqore_glass_blur")
internal val QoreMotionSpeedKey = floatPreferencesKey("hiqore_motion_speed")
internal val QoreGlassStyleKey = stringPreferencesKey("hiqore_glass_style")
internal val QoreGlassColorLiftKey = floatPreferencesKey("hiqore_glass_color_lift")
internal val QoreGlassBendKey = stringPreferencesKey("hiqore_glass_bend")
internal val QoreGlassRimStyleKey = stringPreferencesKey("hiqore_glass_rim_style")
internal val QoreGlassRimWidthKey = floatPreferencesKey("hiqore_glass_rim_width")
internal val QoreGlassDispersionKey = floatPreferencesKey("hiqore_glass_dispersion")
internal val QoreGlassGlowModeKey = stringPreferencesKey("hiqore_glass_glow_mode")
internal val QoreGlassGlowStrengthKey = floatPreferencesKey("hiqore_glass_glow_strength")
internal val QoreGlassNavRoundedKey = booleanPreferencesKey("hiqore_glass_nav_rounded")
internal val QoreGlassMiniRoundedKey = booleanPreferencesKey("hiqore_glass_mini_rounded")
private val QoreLegacyGlassPillModeKey = stringPreferencesKey("hiqore_glass_pill_mode")
internal val QoreGlassPillModeKey = stringPreferencesKey("hiqore_glass_pill_mode_v2")

// 3.4.1–3.4.4.4 shipped or reset the tab lens to Off. Recover the visible
// optical default once; a new explicit Off/Pressed choice is still authoritative.
internal fun recoveredPillMode(legacy: String, current: String? = null): String =
    current?.takeIf { it in setOf("off", "pressed", "always") }
        ?: if (legacy == "pressed") "pressed" else "always"

@Composable
internal fun rememberRecoveredGlassPillMode(): androidx.compose.runtime.MutableState<String> {
    val (legacy) = rememberPreference(QoreLegacyGlassPillModeKey, "off")
    return rememberPreference(QoreGlassPillModeKey, recoveredPillMode(legacy))
}
internal val QoreGlassPillPlainKey = booleanPreferencesKey("hiqore_glass_pill_plain")
internal val QoreGlassBarsKey = booleanPreferencesKey("hiqore_glass_area_bars")
internal val QoreGlassPlayerKey = booleanPreferencesKey("hiqore_glass_area_player")
internal val QoreGlassOverlaysKey = booleanPreferencesKey("hiqore_glass_area_overlays")
internal val QoreGlassCardsKey = booleanPreferencesKey("hiqore_glass_area_cards")

internal fun qoreUnit(value: Float, fallback: Float = .5f): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else fallback

internal fun qoreRange(value: Float, min: Float, max: Float, fallback: Float): Float =
    if (value.isFinite()) value.coerceIn(min, max) else fallback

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
    val glassTint: Float = QoreDefaultGlassTint,
    val glassEdge: Float = .5f,
    val glassBlur: Boolean = true,
    val motionSpeed: Float = .5f,
    val glassStyle: String = "regular",
    val glassColorLift: Float = 0.35f,
    val glassBend: String = "smooth",
    val glassRimStyle: String = "normal",
    val glassRimWidth: Float = 0.6f,
    val glassDispersion: Float = 0f,
    val glassGlowMode: String = "none",
    val glassGlowStrength: Float = 0.03f,
    val glassNavRounded: Boolean = false,
    val glassMiniRounded: Boolean = true,
    val glassPillMode: String = "always",
    val glassPillPlain: Boolean = false,
    val glassBars: Boolean = true,
    val glassPlayer: Boolean = true,
    val glassOverlays: Boolean = true,
    val glassCards: Boolean = true,
    val ambientWaves: Boolean = true,
    val waveIntensity: Float = QoreDefaultWaveIntensity,
    val ambientThermalEarly: Boolean = true,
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
        thermal >= 1 && appearance.immersive -> appearance.copy(profile = "balanced")
        else -> appearance
    }
}

val LocalQoreAppearance = compositionLocalOf { QoreAppearance() }
internal val LocalQoreArtworkSeed = compositionLocalOf { Color(0xFF337C48) }
internal val LocalQoreAmbientSeed = compositionLocalOf { Color(0xFF337C48) }

@Composable
internal fun qoreGlassArtworkSeed(area: QoreGlassArea): Color =
    if (area == QoreGlassArea.Player) LocalQoreArtworkSeed.current else LocalQoreAmbientSeed.current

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
    val (glassTint) = rememberPreference(QoreGlassTintKey, QoreDefaultGlassTint)
    val (glassEdge) = rememberPreference(QoreGlassEdgeKey, .5f)
    val (glassBlur) = rememberPreference(QoreGlassBlurKey, true)
    val (speed) = rememberPreference(QoreMotionSpeedKey, .5f)
    val (glassStyle) = rememberPreference(QoreGlassStyleKey, "regular")
    val (glassColorLift) = rememberPreference(QoreGlassColorLiftKey, 0.35f)
    val (glassBend) = rememberPreference(QoreGlassBendKey, "smooth")
    val (glassRimStyle) = rememberPreference(QoreGlassRimStyleKey, "normal")
    val (glassRimWidth) = rememberPreference(QoreGlassRimWidthKey, 0.6f)
    val (glassDispersion) = rememberPreference(QoreGlassDispersionKey, 0f)
    val (glassGlowMode) = rememberPreference(QoreGlassGlowModeKey, "none")
    val (glassGlowStrength) = rememberPreference(QoreGlassGlowStrengthKey, 0.03f)
    val (glassNavRounded) = rememberPreference(QoreGlassNavRoundedKey, false)
    val (glassMiniRounded) = rememberPreference(QoreGlassMiniRoundedKey, true)
    val (glassPillMode) = rememberRecoveredGlassPillMode()
    val (glassPillPlain) = rememberPreference(QoreGlassPillPlainKey, false)
    val (glassBars) = rememberPreference(QoreGlassBarsKey, true)
    val (glassPlayer) = rememberPreference(QoreGlassPlayerKey, true)
    val (glassOverlays) = rememberPreference(QoreGlassOverlaysKey, true)
    val (glassCards) = rememberPreference(QoreGlassCardsKey, true)
    val (waves) = rememberPreference(QoreAmbientWavesKey, true)
    val (waveIntensity) = rememberPreference(QoreAmbientWaveIntensityKey, QoreDefaultWaveIntensity)
    val (thermalEarly) = rememberPreference(QoreAmbientThermalKey, true)
    return QoreAppearance(
        mode = mode,
        profile = profile,
        global = global,
        intensity = qoreUnit(intensity, .68f),
        shade = qoreUnit(shade, .32f),
        motion = motion,
        glassEnabled = glassEnabled,
        glassOpacity = qoreUnit(glassOpacity),
        glassTint = qoreUnit(glassTint, QoreDefaultGlassTint),
        glassEdge = qoreUnit(glassEdge),
        glassBlur = glassBlur,
        motionSpeed = qoreUnit(speed),
        glassStyle = glassStyle,
        glassColorLift = qoreRange(glassColorLift, 0f, 0.8f, 0.35f),
        glassBend = glassBend,
        glassRimStyle = glassRimStyle,
        glassRimWidth = qoreRange(glassRimWidth, 0f, 2.5f, 0.6f),
        glassDispersion = qoreRange(glassDispersion, 0f, 0.10f, 0f),
        glassGlowMode = glassGlowMode,
        glassGlowStrength = qoreRange(glassGlowStrength, 0f, 0.12f, 0.03f),
        glassNavRounded = glassNavRounded,
        glassMiniRounded = glassMiniRounded,
        glassPillMode = glassPillMode,
        glassPillPlain = glassPillPlain,
        glassBars = glassBars,
        glassPlayer = glassPlayer,
        glassOverlays = glassOverlays,
        glassCards = glassCards,
        ambientWaves = waves,
        waveIntensity = qoreUnit(waveIntensity, QoreDefaultWaveIntensity),
        ambientThermalEarly = thermalEarly,
    )
}

internal data class QoreColors(val surface: Color, val glow: Color, val accent: Color, val gold: Color)
internal fun QoreAppearance.colors(seed: Color): QoreColors = when (mode) {
    "dynamic" -> ArtworkPalette.from(seed).let {
        QoreColors(it.surface, it.container, it.accent, lerp(it.accent, Color.White, .18f))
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
