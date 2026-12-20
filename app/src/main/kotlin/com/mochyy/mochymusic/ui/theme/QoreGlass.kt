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
    fun tokens(appearance: QoreAppearance): QoreGlassTokens {
        if (appearance.mode == "amoled") return QoreGlassTokens(1f, 0f, .14f, 0f, false, false)
        return when {
            appearance.economy -> QoreGlassTokens(1f, .13f, .13f, .07f, false, false)
            appearance.immersive -> QoreGlassTokens(.90f, .43f, .28f, .23f, true, true)
            else -> QoreGlassTokens(.94f, .28f, .21f, .15f, true, false)
        }
    }
}

@Composable
internal fun qoreGlassEnabled(respectGlobal: Boolean = true): Boolean {
    val appearance = LocalQoreAppearance.current
    return (!respectGlobal || appearance.global) &&
        ActiveSkin.theme == null && ActiveSkin.appBackground == null
}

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
    val tokens = remember(appearance.mode, appearance.profile) { QoreGlassPolicy.tokens(appearance) }
    val foundation = remember(tones, tokens, appearance.shade) {
        lerp(tones.surface, Color.Black, appearance.shade * .26f)
    }
    val top = remember(tones, tokens, foundation, appearance.intensity) {
        lerp(foundation, tones.glow, tokens.glowMix * appearance.intensity)
    }
    // Keep opacity at or above 90% on active profiles so bright backgrounds cannot wash out labels.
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
    return clip(shape).background(fill, shape).border(BorderStroke(1.dp, edge), shape)
}
