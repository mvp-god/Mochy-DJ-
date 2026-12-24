package com.mochyy.mochymusic.ui.theme

import android.os.Build
import com.mochyy.mochymusic.LocalAmbientGlassState
import com.mochyy.mochymusic.LocalAppContentObscured
import com.mochyy.mochymusic.ui.component.qoreSharedBackdropSurface
import com.mochyy.mochymusic.ui.component.QoreBackdropGlassSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.constants.BlurQuality
import com.mochyy.mochymusic.constants.ChromeGlassStyle
import com.mochyy.mochymusic.constants.ChromeGlassStyleKey
import com.mochyy.mochymusic.constants.DisableBlurKey
import com.mochyy.mochymusic.modules.skin.ActiveGlass
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.component.LocalBlurQuality
import com.mochyy.mochymusic.ui.component.qoreNativeOpticalSurface
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference

/**
 * Target UI area for global Liquid Glass 2.0 and Look modules.
 */
enum class QoreGlassArea {
    Bars,
    Player,
    Overlays,
    Cards,
}

/**
 * Native, light-weight glass material tokens shared by cards, menus and controls.
 */
internal data class QoreGlassTokens(
    val fillAlpha: Float,
    val glowMix: Float,
    val edgeAlpha: Float,
    val accentEdge: Float,
    val nativeBlur: Boolean,
    val grain: Boolean,
)

/**
 * Calibrated optical parameters shared between HiQore Liquid Glass 2.0 and compatible
 * AGSL Look modules (such as VitroGlass).
 */
@Immutable
data class QoreOpticalConfig(
    val blurDp: Float = 3.5f,
    val marginDp: Float = 4f,
    val bevelDp: Float = 14f,
    val depthDp: Float = 20f,
    val falloff: Float = 2f,
    val dispersion: Float = 0f,
    val saturation: Float = 1.05f,
    val veil: Float = 0.35f,
    val highlight: Float = 0.8f,
    val rimFloor: Float = 0.11f,
    val rimWidthDp: Float = 1.1f,
    val rimVivid: Float = 0.58f,
    val rimCorners: Float = 0f,
    val rimReach: Float = 0f,
    val rimThick: Float = 0.6f,
    val glow: Float = 0.03f,
    val glowWidthDp: Float = 14f,
    val glowShape: Float = 0f,
    val lightMode: Float = 0f,
    val tintAlpha: Float = 0.30f,
    val dimming: Float = 0f,
    val frosted: Float = 0f,
    val navCornerDp: Float = 0f,
    val miniCornerDp: Float = 20f,
    val pillGlass: Float = 0f,
    val pillOwn: Float = 0f,
    val outline: Boolean = false,
    val shadow: Boolean = true,
) {
    fun toUniformMap(): Map<String, Float> = mapOf(
        "bevel" to bevelDp,
        "depth" to depthDp,
        "falloff" to falloff,
        "dispersion" to dispersion,
        "saturation" to saturation,
        "veil" to veil,
        "highlight" to highlight,
        "rimFloor" to rimFloor,
        "rimWidth" to rimWidthDp,
        "rimVivid" to rimVivid,
        "rimCorners" to rimCorners,
        "rimReach" to rimReach,
        "rimThick" to rimThick,
        "glow" to glow,
        "glowWidth" to glowWidthDp,
        "glowShape" to glowShape,
        "lightMode" to lightMode,
        "tintAlpha" to tintAlpha,
        "dimming" to dimming,
        "frosted" to frosted,
        "navCorner" to navCornerDp,
        "miniCorner" to miniCornerDp,
        "pillGlass" to pillGlass,
        "pillOwn" to pillOwn,
    )
}

internal object QoreGlassPolicy {
    fun edgeMultiplier(appearance: QoreAppearance): Float = qoreUnit(appearance.glassEdge) * 2f

    fun tokens(appearance: QoreAppearance): QoreGlassTokens {
        val base = when {
            appearance.mode == "amoled" -> QoreGlassTokens(1f, 0f, .14f, 0f, false, false)
            appearance.economy -> QoreGlassTokens(1f, .13f, .13f, .07f, false, false)
            appearance.immersive -> QoreGlassTokens(.90f, .43f, .28f, .23f, true, true)
            else -> QoreGlassTokens(.94f, .28f, .21f, .15f, true, false)
        }
        val edge = edgeMultiplier(appearance)
        val opaque = appearance.economy || appearance.mode == "amoled"
        val blur = base.nativeBlur && appearance.glassBlur
        return base.copy(
            fillAlpha = if (opaque) 1f else (base.fillAlpha + (qoreUnit(appearance.glassOpacity) - .5f) * .24f).coerceIn(.88f, 1f),
            edgeAlpha = (base.edgeAlpha * edge).coerceAtMost(if (appearance.economy) .18f else .56f),
            accentEdge = (base.accentEdge * edge).coerceAtMost(if (appearance.economy) .10f else .46f),
            nativeBlur = blur,
            grain = base.grain && blur,
        )
    }

    // Chrome already samples the app's existing blurred backdrop. Never use a lower
    // tint than .68 on legacy flat frost, even on brightly coloured pages behind the controls.
    fun chromeTint(appearance: QoreAppearance): Float {
        val base = if (appearance.immersive) .72f else .81f
        return (base + (qoreUnit(appearance.glassOpacity) - .5f) * .24f).coerceIn(.68f, 1f)
    }

    /**
     * Kept for backward compatibility with 3.4 optical lens tests and callers.
     */
    fun refraction(appearance: QoreAppearance, nativeGlass: Boolean, api: Int): Float =
        if (api >= 33 && nativeGlass && appearance.glassEnabled && appearance.immersive &&
            tokens(appearance).nativeBlur) qoreUnit(appearance.glassEdge) else 0f

    /**
     * Whether full AGSL Liquid Glass 2.0 optical rendering is active on Android 13+.
     * Active in both Immersive (Ultra) and Balanced profiles unless Classic frost, Economy,
     * AMOLED, or blur-off is selected.
     */
    fun nativeOpticalActive(appearance: QoreAppearance, nativeGlass: Boolean, api: Int): Boolean =
        api >= 33 && nativeGlass && appearance.glassEnabled && !appearance.economy &&
            appearance.mode != "amoled" && tokens(appearance).nativeBlur &&
            appearance.glassStyle != "classic"

    fun enabled(appearance: QoreAppearance, respectGlobal: Boolean, lookOverride: Boolean): Boolean =
        appearance.glassEnabled && (!respectGlobal || appearance.global) && !lookOverride

    // Repeated page surfaces can use the cached glass gradient instead of allocating an
    // optical shader per card. An explicit module retains its existing material.
    fun surfaceOpticsAllowed(lightweight: Boolean, moduleGlass: Boolean): Boolean =
        !lightweight || moduleGlass

    /** Real background refraction for visible page cards, with one ambient capture.
     * Separate windows/explicit Look materials still use their own material. */
    fun sharedCardLens(appearance: QoreAppearance, ready: Boolean, visible: Boolean,
                       blurDisabled: Boolean, moduleGlass: Boolean, api: Int): Boolean =
        ready && visible && !blurDisabled && !moduleGlass &&
            appearance.glassStyle in setOf("regular", "clear") &&
            nativeOpticalActive(appearance, nativeGlass = true, api = api)

    // The user's original 2.4.0 archive is already part of the repository. If
    // it is still selected as a Look, native changes would otherwise be bypassed.
    // Only this exact, fingerprinted legacy source is eligible; no other module
    // source or its settings is replaced, and deliberate frost/no-bend remains.
    fun isOriginalVitro(glass: ActiveGlass): Boolean {
        if (glass.moduleId != "vitro-glass-global" || !glass.isNative) return false
        val source = glass.shaderSource ?: return false
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(source.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return hash == "e1b7fa6ce16b4bf5109a9ef771328fe7be6665761ba9d7b4549372df23fa908e"
    }

    fun recoveredVitro(glass: ActiveGlass, appearance: QoreAppearance,
                       verified: Boolean, api: Int): ActiveGlass {
        if (!verified || api < 33 || appearance.economy || appearance.mode == "amoled" ||
            (glass.uniforms["frosted"] ?: 0f) >= .5f ||
            (glass.uniforms["depth"] ?: 20f) <= 0f
        ) return glass
        val u = glass.uniforms.toMutableMap()
        // Keep explicit module settings. Missing uniforms use the 3.4.1 lens.
        u.putIfAbsent("depth", 20f)
        u.putIfAbsent("bevel", 14f)
        u.putIfAbsent("tintAlpha", .30f)
        if ((u["pillGlass"] ?: 0f) == 0f) {
            u["pillGlass"] = when (appearance.glassPillMode) {
                "always" -> 2f
                "pressed" -> 1f
                else -> 0f
            }
        }
        return ActiveGlass(
            moduleId = glass.moduleId, shader = glass.shader, blurDp = glass.blurDp,
            marginDp = glass.marginDp, uniforms = u, outline = glass.outline,
            shadow = glass.shadow, drawsPill = glass.drawsPill, isNative = true,
            fallback = glass.fallback, shaderSource = QoreBackdropGlassSource,
            wholeApp = glass.wholeApp,
        )
    }

    fun isRecoveredVitro(glass: ActiveGlass?): Boolean =
        glass?.moduleId == "vitro-glass-global" && glass.shaderSource == QoreBackdropGlassSource

    fun recoveryChromeTint(appearance: QoreAppearance, optical: Boolean): Float =
        if (optical) nativeLensTint(appearance, QoreGlassArea.Bars) else chromeTint(appearance)

    fun recoveryScrimAlpha(optical: Boolean): Float = if (optical) .48f else 1f

    // Bound individual GPU regions including bleed; oversized panels use the
    // zero-capture material rather than allocating a screen-sized effect.
    fun cardLensRegionAllowed(widthPx: Int, heightPx: Int, marginPx: Int, density: Float): Boolean {
        if (widthPx <= 0 || heightPx <= 0 || marginPx < 0 || !density.isFinite() || density <= 0f) return false
        val w = widthPx.toLong() + 2L * marginPx
        val h = heightPx.toLong() + 2L * marginPx
        return heightPx / density <= 280f && w <= 4096 && h <= 2048 && w * h <= 1_200_000L
    }

    // Only one layer owns a rim. Explicit Look modules retain their decision;
    // native/flat Qore chrome already paints one and must not get another hairline.
    fun chromeLegacyOutline(moduleOutline: Boolean?, qoreOwnsRim: Boolean): Boolean =
        moduleOutline ?: !qoreOwnsRim

    // Native appearance defaults follow the original Vitro clear lens. Explicit Frosted,
    // Classic and installed module materials retain their stronger privacy/contrast tint.
    fun nativeLensTint(appearance: QoreAppearance, area: QoreGlassArea): Float {
        val opacity = qoreUnit(appearance.glassOpacity)
        val frosted = appearance.glassStyle == "frosted" || appearance.glassStyle == "classic"
        if (frosted) return legibleTintAlpha(when (area) {
            QoreGlassArea.Bars -> .15f + opacity * .70f
            QoreGlassArea.Player -> .24f + opacity * .64f
            QoreGlassArea.Cards -> .56f + opacity * .38f
            QoreGlassArea.Overlays -> .68f + opacity * .28f
        }, area)
        // Restore 3.4.1's regular material. Clear remains a separate, lighter option.
        if (appearance.glassStyle == "regular" && appearance.glassBend != "off" && appearance.glassEdge > 0f) {
            return legibleTintAlpha(when (area) {
                QoreGlassArea.Bars -> .60f * opacity
                QoreGlassArea.Player -> .20f + .52f * opacity
                QoreGlassArea.Cards -> .54f + .36f * opacity
                QoreGlassArea.Overlays -> .66f + .28f * opacity
            }, area)
        }
        return when (area) {
            QoreGlassArea.Bars -> .04f + opacity * .38f
            QoreGlassArea.Player -> .10f + opacity * .42f
            QoreGlassArea.Cards -> .30f + opacity * .36f
            QoreGlassArea.Overlays -> .42f + opacity * .48f
        }
    }

    fun aquaTouchAllowed(appearance: QoreAppearance, motionAllowed: Boolean, lookOverride: Boolean): Boolean =
        appearance.glassEnabled && appearance.global && appearance.motion && !appearance.economy &&
            appearance.mode != "amoled" && appearance.glassStyle != "classic" &&
            motionAllowed && !lookOverride

    const val AquaTouchRiseMillis = 60
    const val AquaTouchFadeMillis = 160
    const val AquaTouchDuration = AquaTouchRiseMillis + AquaTouchFadeMillis

    fun aquaWaveScale(progress: Float): Float {
        val remaining = 1f - progress.coerceIn(0f, 1f)
        return 1f - .86f * remaining * remaining
    }

    fun aquaWaveAlpha(progress: Float): Float {
        val elapsed = progress.coerceIn(0f, 1f) * AquaTouchDuration
        return if (elapsed < AquaTouchRiseMillis) elapsed / AquaTouchRiseMillis
        else (AquaTouchDuration - elapsed) / AquaTouchFadeMillis
    }

    fun signatureLensDemand(
        visible: Boolean,
        appearance: QoreAppearance,
        areaEnabled: Boolean,
        blurDisabled: Boolean,
        api: Int,
    ): Boolean = visible && areaEnabled && !blurDisabled &&
        nativeOpticalActive(appearance, nativeGlass = true, api = api)

    fun areaFlag(appearance: QoreAppearance, area: QoreGlassArea): Boolean = when (area) {
        QoreGlassArea.Bars -> appearance.glassBars
        QoreGlassArea.Player -> appearance.glassPlayer
        QoreGlassArea.Overlays -> appearance.glassOverlays
        QoreGlassArea.Cards -> appearance.glassCards
    }

    fun moduleGlobalAllowed(glass: ActiveGlass?, area: QoreGlassArea): Boolean {
        if (glass == null) return false
        if (area == QoreGlassArea.Bars) return true
        if (!glass.wholeApp) return false
        if ((glass.uniforms["globalGlass"] ?: 1f) < 0.5f) return false
        val areaKey = when (area) {
            QoreGlassArea.Bars -> "areaBars"
            QoreGlassArea.Player -> "areaPlayer"
            QoreGlassArea.Overlays -> "areaOverlays"
            QoreGlassArea.Cards -> "areaCards"
        }
        return (glass.uniforms[areaKey] ?: 1f) >= 0.5f
    }

    fun areaEnabled(
        appearance: QoreAppearance,
        area: QoreGlassArea,
        respectGlobal: Boolean,
        lookOverride: Boolean,
        moduleGlobal: Boolean = false,
    ): Boolean {
        if (moduleGlobal && !appearance.economy && appearance.mode != "amoled") return true
        return enabled(appearance, respectGlobal, lookOverride) && areaFlag(appearance, area)
    }

    // Inner controls already have an optical parent. A small tonal fill and rim preserve
    // separation without introducing another shader or screen capture.
    fun nestedWellAlpha(appearance: QoreAppearance, selected: Boolean): Float = when {
        appearance.mode == "amoled" -> if (selected) 0.14f else 0.06f
        appearance.economy -> if (selected) 0.18f else 0.09f
        else -> if (selected) 0.16f else 0.075f
    }

    // A disabled Qore material restores legacy chrome; modules must retain their own capture.
    fun backdropCapture(appearance: QoreAppearance, nativeGlass: Boolean, moduleGlass: Boolean): Boolean =
        moduleGlass || !nativeGlass || tokens(appearance).nativeBlur

    /**
     * Ensures multi-line text surfaces (sheets, menus, dialogs, cards) remain legible over bright
     * artwork while allowing floating bars and pills to stay crystal-transparent.
     */
    fun legibleTintAlpha(rawTint: Float, area: QoreGlassArea): Float {
        val clean = if (rawTint.isFinite()) rawTint.coerceIn(0f, 0.96f) else 0.30f
        return when (area) {
            QoreGlassArea.Bars -> clean.coerceIn(0.08f, 0.85f)
            QoreGlassArea.Player -> clean.coerceIn(0.24f, 0.88f)
            QoreGlassArea.Cards -> maxOf(clean, 0.56f).coerceIn(0.56f, 0.94f)
            QoreGlassArea.Overlays -> maxOf(clean, 0.68f).coerceIn(0.68f, 0.96f)
        }
    }

    /**
     * Resolves full optical glass uniforms from HiQore's native appearance settings.
     */
    fun opticalConfig(
        appearance: QoreAppearance,
        area: QoreGlassArea = QoreGlassArea.Bars,
        lowQuality: Boolean = false,
    ): QoreOpticalConfig {
        val refracting = appearance.glassBend != "off" && appearance.glassEdge > 0f &&
            appearance.glassStyle in setOf("regular", "clear")
        val (baseBlur, frosted, saturation) = when (appearance.glassStyle) {
            "clear" -> Triple(if (refracting) 1.8f else 1.5f, 0f, 1.0f)
            "frosted" -> Triple(14f, 1f, 1.1f)
            "classic" -> Triple(16f, 1f, 1.0f)
            else -> if (refracting) Triple(3.5f, 0f, 1.05f) else Triple(3f, 0f, 1.0f)
        }
        val edgeScale = edgeMultiplier(appearance).coerceIn(0f, 1.5f)
        val (bevel, baseDepth, falloff) = when (appearance.glassBend) {
            "subtle" -> Triple(12f, 10f, 2f)
            "strong" -> Triple(12f, 26f, 3f)
            "off" -> Triple(12f, 0f, 2f)
            else -> Triple(14f, 20f, 2f)
        }
        val depth = if (frosted >= 0.5f || appearance.economy) 0f else baseDepth * edgeScale.coerceAtMost(1.35f)

        val highlight: Float
        val rimFloor: Float
        val rimWidth: Float
        val rimVivid: Float
        val rimCorners: Float
        val rimReach: Float
        val lightMode: Float
        when (appearance.glassRimStyle) {
            "ios" -> {
                highlight = 1.0f; rimFloor = 0f; rimWidth = 1.3f; rimVivid = 0.9f
                rimCorners = 0f; rimReach = 0.75f; lightMode = 0f
            }
            "coloros" -> {
                highlight = 1.0f; rimFloor = 0f; rimWidth = 0.9f; rimVivid = 0.3f
                rimCorners = 0.5f; rimReach = 0f; lightMode = 1f
            }
            else -> {
                highlight = if (refracting) .8f else 1f
                rimFloor = if (refracting) .11f else .13f
                rimWidth = if (refracting) 1.1f else 1.25f
                rimVivid = if (refracting) .58f else .68f
                rimCorners = 0f; rimReach = 0f; lightMode = 0f
            }
        }
        val rimThick = qoreRange(appearance.glassRimWidth, 0f, 2.5f, 0.6f) * edgeScale
        val dispersion = if (lowQuality || appearance.economy || frosted >= 0.5f) {
            0f
        } else {
            qoreRange(appearance.glassDispersion, 0f, 0.10f, 0f)
        }
        val veil = qoreRange(appearance.glassColorLift, 0f, 0.8f, 0.35f)
        val glowShape = when (appearance.glassGlowMode) {
            "vertical" -> 1f
            "all" -> 2f
            else -> 0f
        }
        val glow = qoreRange(appearance.glassGlowStrength, 0f, 0.12f, 0.03f)
        val tintAlpha = nativeLensTint(appearance, area)
        val areaBlur = when (area) {
            QoreGlassArea.Overlays -> maxOf(baseBlur, if (frosted >= .5f || (refracting && appearance.glassStyle == "regular")) 12f else 6f)
            QoreGlassArea.Player -> if (appearance.glassStyle == "clear" || !refracting) baseBlur else maxOf(baseBlur, 6f)
            else -> baseBlur
        }
        val pillGlass = when (appearance.glassPillMode) {
            "pressed" -> 1f
            "always" -> 2f
            else -> 0f
        }
        return QoreOpticalConfig(
            blurDp = areaBlur,
            marginDp = 4f,
            bevelDp = bevel,
            depthDp = depth,
            falloff = falloff,
            dispersion = dispersion,
            saturation = saturation,
            veil = veil,
            highlight = highlight,
            rimFloor = rimFloor,
            rimWidthDp = rimWidth,
            rimVivid = rimVivid,
            rimCorners = rimCorners,
            rimReach = rimReach,
            rimThick = rimThick,
            glow = glow,
            glowWidthDp = 14f,
            glowShape = glowShape,
            lightMode = lightMode,
            tintAlpha = tintAlpha,
            dimming = 0f,
            frosted = frosted,
            navCornerDp = if (appearance.glassNavRounded) 20f else 0f,
            miniCornerDp = if (appearance.glassMiniRounded) 20f else 0f,
            pillGlass = pillGlass,
            pillOwn = if (appearance.glassPillPlain) 1f else 0f,
            outline = false,
            shadow = true,
        )
    }

    /**
     * Adapts an installed Look module's [ActiveGlass] uniforms for any app [area], preserving
     * all module optical settings while guaranteeing readable contrast on sheets and cards.
     */
    fun fromModule(
        glass: ActiveGlass,
        area: QoreGlassArea,
        lowQuality: Boolean = false,
    ): QoreOpticalConfig {
        val u = glass.uniforms
        fun num(key: String, default: Float): Float = u[key]?.takeIf { it.isFinite() } ?: default
        val frosted = num("frosted", 0f)
        val rawTint = num("tintAlpha", 0.30f)
        val baseBlur = glass.blurDp.coerceIn(0f, 40f)
        val areaBlur = when (area) {
            QoreGlassArea.Overlays -> maxOf(baseBlur, 10f)
            QoreGlassArea.Player -> maxOf(baseBlur, 5f)
            else -> baseBlur
        }
        return QoreOpticalConfig(
            blurDp = areaBlur,
            marginDp = glass.marginDp.coerceIn(0f, 32f),
            bevelDp = num("bevel", 14f),
            depthDp = if (area == QoreGlassArea.Cards) num("depth", 20f) * 0.65f else num("depth", 20f),
            falloff = num("falloff", 2f),
            dispersion = if (lowQuality || frosted >= 0.5f) 0f else num("dispersion", 0f),
            saturation = num("saturation", 1.05f),
            veil = num("veil", 0.35f),
            highlight = num("highlight", 0.8f),
            rimFloor = num("rimFloor", 0.11f),
            rimWidthDp = num("rimWidth", 1.1f),
            rimVivid = num("rimVivid", 0.58f),
            rimCorners = num("rimCorners", 0f),
            rimReach = num("rimReach", 0f),
            rimThick = num("rimThick", 0.6f),
            glow = num("glow", 0.03f),
            glowWidthDp = num("glowWidth", 14f),
            glowShape = num("glowShape", 0f),
            lightMode = num("lightMode", 0f),
            tintAlpha = legibleTintAlpha(rawTint, area),
            dimming = num("dimming", 0f),
            frosted = frosted,
            navCornerDp = num("navCorner", 0f),
            miniCornerDp = num("miniCorner", 20f),
            pillGlass = num("pillGlass", 0f),
            pillOwn = num("pillOwn", 0f),
            outline = glass.outline,
            shadow = glass.shadow,
        )
    }

    /**
     * Wraps an installed [ActiveGlass] with area-adjusted legibility tint & blur for non-bar surfaces.
     */
    fun adaptedModuleGlass(
        glass: ActiveGlass,
        area: QoreGlassArea,
        lowQuality: Boolean = false,
    ): ActiveGlass {
        if (area == QoreGlassArea.Bars) return glass
        val adapted = fromModule(glass, area, lowQuality)
        return ActiveGlass(
            moduleId = glass.moduleId,
            shader = glass.shader,
            blurDp = adapted.blurDp,
            marginDp = adapted.marginDp,
            uniforms = glass.uniforms + mapOf(
                "tintAlpha" to adapted.tintAlpha,
                "depth" to adapted.depthDp,
                "dispersion" to adapted.dispersion,
            ),
            outline = glass.outline,
            shadow = glass.shadow,
            drawsPill = false,
            isNative = glass.isNative,
            fallback = glass.fallback,
            shaderSource = glass.shaderSource,
            wholeApp = glass.wholeApp,
        )
    }
}

@Composable
internal fun rememberActiveModuleGlassForArea(area: QoreGlassArea): ActiveGlass? {
    val (style) = rememberEnumPreference(ChromeGlassStyleKey, defaultValue = ChromeGlassStyle.FROSTED)
    val (blurOff) = rememberPreference(DisableBlurKey, defaultValue = false)
    val glass = ActiveSkin.glass ?: return null
    if (style != ChromeGlassStyle.MODULE || blurOff || LookTheme.noBlur) return null
    if (!QoreGlassPolicy.moduleGlobalAllowed(glass, area)) return null
    val appearance = LocalQoreAppearance.current
    return remember(glass, appearance) {
        QoreGlassPolicy.recoveredVitro(glass, appearance, QoreGlassPolicy.isOriginalVitro(glass), Build.VERSION.SDK_INT)
    }
}

@Composable
internal fun qoreGlassEnabled(respectGlobal: Boolean = true): Boolean {
    val appearance = LocalQoreAppearance.current
    val moduleGlobal = rememberActiveModuleGlassForArea(QoreGlassArea.Cards) != null
    if (moduleGlobal && !appearance.economy && appearance.mode != "amoled") return true
    return QoreGlassPolicy.enabled(
        appearance,
        respectGlobal,
        lookOverride = ActiveSkin.theme != null || ActiveSkin.appBackground != null,
    )
}

@Composable
internal fun qoreAreaGlassEnabled(
    area: QoreGlassArea,
    respectGlobal: Boolean = true,
): Boolean {
    val appearance = LocalQoreAppearance.current
    val moduleGlobal = rememberActiveModuleGlassForArea(area) != null
    return QoreGlassPolicy.areaEnabled(
        appearance = appearance,
        area = area,
        respectGlobal = respectGlobal,
        lookOverride = ActiveSkin.theme != null || ActiveSkin.appBackground != null,
        moduleGlobal = moduleGlobal,
    )
}

/** Used by the existing capture engine as well as the native blur readers. */
@Composable
internal fun qoreBackdropCaptureEnabled(): Boolean = QoreGlassPolicy.backdropCapture(
    LocalQoreAppearance.current,
    qoreGlassEnabled(),
    moduleGlass = ActiveSkin.glass != null,
)

@Composable
fun qoreGlassContainerColor(
    fallback: Color,
    respectGlobal: Boolean = true,
    area: QoreGlassArea = QoreGlassArea.Cards,
): Color = if (qoreAreaGlassEnabled(area, respectGlobal)) Color.Transparent else LookTheme.cardFill(fallback)

/**
 * Lightweight nested control for a glass parent. Keep native optics on outer containers and
 * preserve the installed Look/module's own colours and borders.
 */
@Composable
internal fun Modifier.qoreNestedGlassWell(
    shape: Shape,
    fallback: Color,
    area: QoreGlassArea = QoreGlassArea.Overlays,
    selected: Boolean = false,
): Modifier {
    if (!qoreAreaGlassEnabled(area) || rememberActiveModuleGlassForArea(area) != null) {
        val border = LookTheme.border
        return clip(shape).background(LookTheme.cardFill(fallback), shape)
            .then(if (border == null) Modifier else Modifier.border(border, shape))
    }
    val appearance = LocalQoreAppearance.current
    val seed = if (appearance.mode == "dynamic") qoreGlassArtworkSeed(area) else Color.Unspecified
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val alpha = QoreGlassPolicy.nestedWellAlpha(appearance, selected)
    val amoled = appearance.mode == "amoled"
    val fill = if (amoled) Color(if (selected) QoreAmoledTones.Highest else QoreAmoledTones.High)
        else if (selected) lerp(Color.White, tones.accent, 0.28f).copy(alpha = alpha)
        else Color.White.copy(alpha = alpha)
    val rim = if (selected) tones.accent.copy(alpha = 0.52f)
        else if (amoled) Color(QoreAmoledTones.SecondaryBorder)
        else Color.White.copy(alpha = 0.12f)
    if (amoled) return clip(shape).background(fill, shape).border(BorderStroke(1.dp, rim), shape)
    // A cached directional highlight gives nested controls the same material language,
    // without recording or refracting the parent glass again.
    val sheen = remember(fill, selected, tones.accent) {
        Brush.verticalGradient(listOf(
            lerp(fill, Color.White.copy(alpha = if (selected) .24f else .15f), .55f),
            fill,
            lerp(fill, tones.accent.copy(alpha = .045f), .35f),
        ))
    }
    return clip(shape).background(sheen, shape).border(BorderStroke(1.dp, rim), shape)
}

/** Keep custom sheet chrome intact; native rows share the parent glass without a new capture. */
@Composable
internal fun Modifier.qoreSheetControl(shape: Shape, fallback: Color, selected: Boolean = false): Modifier =
    if (ActiveSkin.sheet != null) clip(shape).background(fallback, shape)
    else qoreNestedGlassWell(shape, fallback, QoreGlassArea.Overlays, selected)

/**
 * Draws HiQore Liquid Glass 2.0 (or an installed global glass module's optical material)
 * strictly behind the component's content so foreground text and icons remain crisp.
 * Uses native AGSL optical material on Android 13+ and cached directional Compose brushes
 * on Android 8-12 or Economy/AMOLED modes.
 */
@Composable
fun Modifier.qoreGlassSurface(
    shape: Shape,
    fallback: Color,
    respectGlobal: Boolean = true,
    area: QoreGlassArea = QoreGlassArea.Cards,
    cornerRadiusDp: Float = 20f,
    lightweight: Boolean = false,
): Modifier {
    if (!qoreAreaGlassEnabled(area, respectGlobal)) {
        val border = LookTheme.border
        return clip(shape).background(LookTheme.cardFill(fallback))
            .then(if (border == null) Modifier else Modifier.border(border, shape))
    }
    val appearance = LocalQoreAppearance.current
    val lowQuality = LocalBlurQuality.current == BlurQuality.LOW
    val moduleGlass = rememberActiveModuleGlassForArea(area)
    val seed = if (appearance.mode == "dynamic") qoreGlassArtworkSeed(area) else Color.Unspecified
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val tokens = remember(appearance.mode, appearance.profile, appearance.glassOpacity, appearance.glassEdge, appearance.glassBlur) {
        QoreGlassPolicy.tokens(appearance)
    }
    val config = remember(appearance, moduleGlass, area, lowQuality) {
        if (moduleGlass != null) {
            QoreGlassPolicy.fromModule(moduleGlass, area, lowQuality)
        } else {
            QoreGlassPolicy.opticalConfig(appearance, area, lowQuality)
        }
    }
    val foundation = remember(tones, appearance.shade, moduleGlass, appearance.mode) {
        if (moduleGlass != null) Color(0xFF131313)
        else if (appearance.mode == "amoled") Color(QoreAmoledTones.Container)
        else lerp(tones.surface, Color.Black, appearance.shade * .26f)
    }
    val ambient = LocalAmbientGlassState.current
    val (blurOff) = rememberPreference(DisableBlurKey, defaultValue = false)
    val visible = !LocalAppContentObscured.current.value
    if (Build.VERSION.SDK_INT >= 33 && area == QoreGlassArea.Cards && ambient != null &&
        QoreGlassPolicy.sharedCardLens(appearance, ambient.hasBackdropContent, visible,
            blurOff, moduleGlass != null && !QoreGlassPolicy.isRecoveredVitro(moduleGlass), Build.VERSION.SDK_INT)
    ) {
        // The ambient RenderNode contains ONLY background (never this card), so
        // these small clipped lenses cannot recapture themselves or the screen.
        return clip(shape).qoreSharedBackdropSurface(
            state = ambient, config = config, cornerRadiusDp = cornerRadiusDp,
            foundation = foundation, accent = tones.accent,
        )
    }
    if (QoreGlassPolicy.surfaceOpticsAllowed(lightweight, moduleGlass != null) &&
        Build.VERSION.SDK_INT >= 33 && !appearance.economy && appearance.mode != "amoled" &&
        (moduleGlass != null || (appearance.glassBlur && appearance.glassStyle != "classic"))
    ) {
        return clip(shape).qoreNativeOpticalSurface(
            config = config,
            cornerRadiusDp = cornerRadiusDp,
            foundation = foundation,
            glowTone = tones.glow,
            accentTone = tones.accent,
        )
    }
    val top = remember(tones, tokens, foundation, appearance.intensity, config.veil, appearance.mode, moduleGlass) {
        if (appearance.mode == "amoled" && moduleGlass == null) Color(QoreAmoledTones.High)
        else lerp(foundation, tones.glow, (tokens.glowMix * appearance.intensity + config.veil * 0.25f).coerceIn(0f, 0.65f))
    }
    val fillAlpha = if (appearance.economy || appearance.mode == "amoled") 1f
        else if (moduleGlass != null) config.tintAlpha.coerceIn(0.72f, 1f)
        else config.tintAlpha.coerceIn(0.44f, 1f)
    val fill = remember(top, foundation, fillAlpha, config.glow, config.glowShape, appearance.economy, appearance.mode) {
        val innerBoost = if (config.glowShape > 0.5f) config.glow * 1.4f else 0f
        Brush.verticalGradient(
            listOf(
                lerp(top, Color.White, innerBoost.coerceIn(0f, 0.16f)).copy(alpha = fillAlpha),
                top.copy(alpha = fillAlpha * if (appearance.economy || appearance.mode == "amoled") 1f else .82f),
                foundation.copy(alpha = fillAlpha),
            ),
        )
    }
    val rimStrength = (config.highlight * config.rimThick).coerceIn(0f, 1.5f)
    val edgeAlpha = if (appearance.mode == "amoled" && moduleGlass == null) (0.32f * QoreGlassPolicy.edgeMultiplier(appearance)).coerceIn(0f, .48f)
        else if (appearance.economy) tokens.edgeAlpha else (0.18f * rimStrength).coerceIn(0f, 0.56f)
    val accentAlpha = if (appearance.economy) tokens.accentEdge else (0.14f * rimStrength * (0.5f + config.rimVivid)).coerceIn(0f, 0.48f)
    val nativeAmoled = appearance.mode == "amoled" && moduleGlass == null
    val edge = remember(tones, edgeAlpha, accentAlpha, config.lightMode, config.rimReach, nativeAmoled) {
        if (nativeAmoled) {
            val edgeColor = Color.White.copy(alpha = edgeAlpha)
            Brush.linearGradient(listOf(edgeColor, edgeColor))
        } else if (config.lightMode > 0.5f) {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = edgeAlpha),
                    tones.accent.copy(alpha = accentAlpha * 0.35f),
                    Color.White.copy(alpha = edgeAlpha * 0.75f),
                ),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = edgeAlpha),
                    tones.accent.copy(alpha = if (config.rimReach > 0f) accentAlpha * 0.30f else accentAlpha),
                    Color.White.copy(alpha = if (config.rimReach > 0f) edgeAlpha * 0.10f else edgeAlpha * .24f),
                    tones.gold.copy(alpha = if (config.rimReach > 0f) edgeAlpha * 0.85f else accentAlpha * .45f),
                ),
                start = Offset.Zero,
                end = Offset(400f, 400f),
            )
        }
    }
    return clip(shape).background(fill, shape)
        .then(if (edgeAlpha > 0f || accentAlpha > 0f) Modifier.border(BorderStroke(1.dp, edge), shape) else Modifier)
}
