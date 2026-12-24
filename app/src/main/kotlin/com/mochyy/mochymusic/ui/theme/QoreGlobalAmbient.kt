package com.mochyy.mochymusic.ui.theme

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.utils.AppMotion
import kotlinx.coroutines.delay

/** Provided by the one MainActivity backdrop; child pages must not start renderers. */
internal val LocalQoreAmbientHost = compositionLocalOf { false }

@Composable
internal fun qoreAmbientPageColor(fallback: Color): Color =
    if (LocalQoreAmbientHost.current) Color.Transparent else fallback

/** Aqua geometry is static. Only a new dynamic artwork color can start a bounded transition. */
internal object QoreAmbientPolicy {
    const val PaletteTransitionMs = 3000L

    data class Plan(val paletteFrameIntervalMs: Long, val textureAlpha: Float) {
        fun transitionSteps(paletteChanged: Boolean): Int =
            if (!paletteChanged || paletteFrameIntervalMs <= 0L) 0
            else ((PaletteTransitionMs + paletteFrameIntervalMs - 1L) / paletteFrameIntervalMs).toInt()
    }

    fun host(appearance: QoreAppearance, externalBackground: Boolean): Boolean =
        appearance.global && !externalBackground

    fun plan(
        appearance: QoreAppearance, visible: Boolean, appMotion: Boolean,
        systemScale: Float, thermal: Int, saver: Boolean, externalBackground: Boolean,
    ): Plan {
        val hosted = host(appearance, externalBackground)
        val constrained = appearance.economy || saver || thermal >= 2 ||
            (thermal == 1 && appearance.ambientThermalEarly)
        val strength = if (hosted && appearance.ambientWaves)
            qoreUnit(appearance.waveIntensity, QoreDefaultWaveIntensity) else 0f
        val interval = when {
            !hosted || !visible || appearance.mode != "dynamic" ||
                !appearance.motion || !appMotion || !systemScale.isFinite() || systemScale <= 0f ||
                appearance.economy || saver || thermal !in 0..1 -> 0L
            thermal == 1 && appearance.ambientThermalEarly -> 167L
            appearance.immersive -> 50L
            else -> 84L
        }
        return Plan(interval, QoreAquaPolicy.textureAlpha(strength, appearance.mode == "amoled", constrained))
    }

    fun fraction(elapsedMs: Long): Float =
        (elapsedMs.coerceIn(0L, PaletteTransitionMs).toFloat() / PaletteTransitionMs)
}

/** Immutable palette; the one cached texture does not change when artwork colors crossfade. */
private fun blend(from: QoreColors, to: QoreColors, fraction: Float) = QoreColors(
    lerp(from.surface, to.surface, fraction),
    lerp(from.glow, to.glow, fraction),
    lerp(from.accent, to.accent, fraction),
    lerp(from.gold, to.gold, fraction),
)

private data class AmbientPaints(
    val background: Brush?, val waterTint: ColorFilter,
)

private fun paints(
    colors: QoreColors, w: Float, h: Float, intensity: Float, shade: Float, amoled: Boolean,
): AmbientPaints {
    val shaded = lerp(colors.surface, Color.Black, shade * .72f)
    val background = if (amoled) null else Brush.linearGradient(
        listOf(lerp(shaded, colors.glow, intensity * .40f), shaded, Color.Black),
        start = Offset.Zero, end = Offset(w * .76f, h),
    )
    // The source is an original monochrome luminance/alpha water texture. Its
    // broad liquid fields and realistic caustics are preserved by a single tint.
    // AMOLED starts from true black with nearly black neutral reflections.
    val tint = if (amoled) Color.White else lerp(colors.accent, colors.glow, .18f)
    return AmbientPaints(background, ColorFilter.tint(tint))
}

/**
 * One static app-level backdrop. Only a changed dynamic artwork palette may produce
 * a finite color crossfade; no periodic texture movement or idle animation job.
 * Draw-only palette state and one cached low-resolution texture avoid screen recomposition.
 * The expanded player uses its unchanged QoreAmbientBackdrop instead.
 */
@Composable
internal fun QoreGlobalAmbientBackdrop(
    modifier: Modifier, artworkSeed: Color, visible: Boolean, thermal: Int, saver: Boolean,
) {
    val appearance = LocalQoreAppearance.current
    val external = ActiveSkin.appBackground != null || ActiveSkin.theme != null
    if (!QoreAmbientPolicy.host(appearance, external)) return
    val seed = if (appearance.mode == "dynamic") artworkSeed else Color.Unspecified
    val target = remember(appearance.mode, seed) {
        val colors = appearance.colors(seed)
        // Keep the fixed brand-gold token in Original, not in the cover-driven caustics.
        if (appearance.mode == "dynamic") colors.copy(gold = lerp(colors.accent, colors.glow, .35f)) else colors
    }
    val plan = QoreAmbientPolicy.plan(appearance, visible, AppMotion.enabled,
        AppMotion.durationScale.scaleFactor, thermal, saver, external)
    val palette = remember { mutableStateOf(target) }
    // Entering AMOLED or a fixed color mode snaps immediately. No motion in the water.
    val amoled = appearance.mode == "amoled"
    val texture = if (plan.textureAlpha > 0f) ImageBitmap.imageResource(R.drawable.qore_aqua_water) else null
    LaunchedEffect(target, plan.paletteFrameIntervalMs) {
        val steps = plan.transitionSteps(palette.value != target)
        if (steps == 0) {
            palette.value = target
            return@LaunchedEffect
        }
        val start = palette.value
        val startAt = SystemClock.elapsedRealtime()
        // Strict upper bound even with an interrupted/cancelled frame. No ticker
        // when the palette is already settled; a new artwork cancels this one.
        repeat(steps) {
            delay(plan.paletteFrameIntervalMs)
            val f = QoreAmbientPolicy.fraction(SystemClock.elapsedRealtime() - startAt)
            if (f >= 1f) {
                palette.value = target
                return@LaunchedEffect
            }
            palette.value = blend(start, target, f * f * (3f - 2f * f))
        }
        palette.value = target
    }
    Box(modifier.drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        // Centered aspect-preserving crop, computed only when draw cache changes.
        val crop = texture?.let { QoreAquaPolicy.centeredCrop(w, h, it.width, it.height) }
        val drawSize = crop?.let { IntSize(it.width, it.height) }
        val drawOffset = crop?.let { IntOffset(it.left, it.top) }
        var lastPalette: QoreColors? = null
        var lastPaints: AmbientPaints? = null
        onDrawBehind {
            val current = if (plan.paletteFrameIntervalMs <= 0L) target else palette.value
            val paint = lastPaints?.takeIf { current == lastPalette } ?: paints(
                current, w, h, appearance.intensity, appearance.shade, amoled,
            ).also { lastPalette = current; lastPaints = it }
            if (amoled) drawRect(Color.Black) else paint.background?.let { drawRect(it) }
            if (texture != null && drawSize != null && drawOffset != null) {
                clipRect {
                    drawImage(texture, dstOffset = drawOffset, dstSize = drawSize,
                        alpha = plan.textureAlpha, colorFilter = paint.waterTint, filterQuality = FilterQuality.Low)
                }
            }
        }
    })
}
