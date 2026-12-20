package com.mochyy.mochymusic.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.modules.skin.ActiveSkin

/**
 * Native, light-weight glass material shared by cards, menus and controls.
 * No bitmap capture, blur, shader, or repeating animation is allocated by this material.
 * Floating chrome may use the already-existing blur engine for actual background blur.
 */
internal data class QoreGlassTokens(
    val fillAlpha: Float,
    val glowMix: Float,
    val edgeAlpha: Float,
    val accentEdge: Float,
    val nativeBlur: Boolean,
    val grain: Boolean,
)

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
    // tint than .68, even on brightly coloured pages behind the controls.
    fun chromeTint(appearance: QoreAppearance): Float {
        val base = if (appearance.immersive) .72f else .81f
        return (base + (qoreUnit(appearance.glassOpacity) - .5f) * .24f).coerceIn(.68f, 1f)
    }

    /**
     * A native chrome-only lens: one bounded extra GPU pass on Android 13+,
     * never on OLED black, economy, blur-disabled or legacy glass.
     */
    fun refraction(appearance: QoreAppearance, nativeGlass: Boolean, api: Int): Float =
        if (api >= 33 && nativeGlass && appearance.glassEnabled && appearance.immersive &&
            tokens(appearance).nativeBlur) qoreUnit(appearance.glassEdge) else 0f

    fun enabled(appearance: QoreAppearance, respectGlobal: Boolean, lookOverride: Boolean): Boolean =
        appearance.glassEnabled && (!respectGlobal || appearance.global) && !lookOverride

    // A disabled Qore material restores legacy chrome; modules must retain their own capture.
    fun backdropCapture(appearance: QoreAppearance, nativeGlass: Boolean, moduleGlass: Boolean): Boolean =
        moduleGlass || !nativeGlass || tokens(appearance).nativeBlur
}

@Composable
internal fun qoreGlassEnabled(respectGlobal: Boolean = true): Boolean {
    val appearance = LocalQoreAppearance.current
    return QoreGlassPolicy.enabled(appearance, respectGlobal,
        lookOverride = ActiveSkin.theme != null || ActiveSkin.appBackground != null)
}

/** Used by the existing capture engine as well as the native blur readers. */
@Composable
internal fun qoreBackdropCaptureEnabled(): Boolean = QoreGlassPolicy.backdropCapture(
    LocalQoreAppearance.current,
    qoreGlassEnabled(),
    moduleGlass = ActiveSkin.glass != null,
)

@Composable
fun qoreGlassContainerColor(fallback: Color, respectGlobal: Boolean = true): Color =
    if (qoreGlassEnabled(respectGlobal)) Color.Transparent else LookTheme.cardFill(fallback)

/**
 * Draws a dark, legible tinted foundation and a directional highlight on the edge;
 * existing Look skins retain their original fill/outline and square-corner policy.
 */
@Composable
fun Modifier.qoreGlassSurface(
    shape: Shape,
    fallback: Color,
    respectGlobal: Boolean = true,
): Modifier {
    if (!qoreGlassEnabled(respectGlobal)) {
        val border = LookTheme.border
        return clip(shape).background(LookTheme.cardFill(fallback))
            .then(if (border == null) Modifier else Modifier.border(border, shape))
    }
    val appearance = LocalQoreAppearance.current
    val seed = if (appearance.mode == "dynamic") LocalQoreArtworkSeed.current else Color.Unspecified
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val tokens = remember(appearance.mode, appearance.profile, appearance.glassOpacity, appearance.glassEdge, appearance.glassBlur) { QoreGlassPolicy.tokens(appearance) }
    val foundation = remember(tones, tokens, appearance.shade) {
        lerp(tones.surface, Color.Black, appearance.shade * .26f)
    }
    val top = remember(tones, tokens, foundation, appearance.intensity) {
        lerp(foundation, tones.glow, tokens.glowMix * appearance.intensity)
    }
    // Clamp translucency to preserve legibility when rendered over bright media.
    val fill = remember(top, foundation, tokens) {
        Brush.verticalGradient(
            listOf(
                top.copy(alpha = tokens.fillAlpha),
                foundation.copy(alpha = tokens.fillAlpha),
            ),
        )
    }
    val edge = remember(tones, tokens) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = tokens.edgeAlpha),
                tones.accent.copy(alpha = tokens.accentEdge),
                Color.White.copy(alpha = tokens.edgeAlpha * .24f),
                tones.gold.copy(alpha = tokens.accentEdge * .45f),
            ),
        )
    }
    return clip(shape).background(fill, shape)
        .then(if (tokens.edgeAlpha > 0f || tokens.accentEdge > 0f) Modifier.border(BorderStroke(1.dp, edge), shape) else Modifier)
}
