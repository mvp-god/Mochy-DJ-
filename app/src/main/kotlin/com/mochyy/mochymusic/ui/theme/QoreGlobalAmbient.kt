package com.mochyy.mochymusic.ui.theme

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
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
import kotlinx.coroutines.isActive
import kotlin.math.sin
import kotlin.math.roundToInt

/** Provided by the one MainActivity backdrop; child pages must not start renderers. */
internal val LocalQoreAmbientHost = compositionLocalOf { false }

@Composable
internal fun qoreAmbientPageColor(fallback: Color): Color =
    if (LocalQoreAmbientHost.current) Color.Transparent else fallback

/** Pure policy. Speeds change caustic travel, not the refresh-rate cap. */
internal object QoreAmbientPolicy {
    const val PaletteTransitionMs = 3000L
    private const val TwoPi = 6.2831855f
    // Twice the prior travel speed, same draw/update budget and bounded displacement.
    internal const val AquaPeriodMs = 10_000f

    data class Plan(val frameIntervalMs: Long, val waveStrength: Float, val waveSpeed: Float) {
        val animated get() = frameIntervalMs > 0L
    }

    fun host(appearance: QoreAppearance, externalBackground: Boolean): Boolean =
        appearance.global && !externalBackground

    fun plan(
        appearance: QoreAppearance, visible: Boolean, appMotion: Boolean,
        systemScale: Float, thermal: Int, saver: Boolean, externalBackground: Boolean,
    ): Plan {
        val strength = qoreUnit(appearance.waveIntensity, QoreDefaultWaveIntensity)
        val speed = qoreUnit(appearance.waveSpeed, QoreDefaultWaveSpeed)
        val eligible = host(appearance, externalBackground) && appearance.ambientWaves &&
            appearance.motion && appMotion && systemScale.isFinite() && systemScale > 0f &&
            !appearance.economy && !saver && thermal in 0..1 && strength > 0f
        val interval = when {
            !eligible || !visible -> 0L
            thermal == 1 && appearance.ambientThermalEarly -> 167L
            appearance.mode == "amoled" -> 125L
            appearance.immersive -> 50L
            else -> 84L
        }
        // Zero speed holds a static pattern; only palette changes may animate.
        return Plan(interval, if (eligible) strength else 0f, speed)
    }

    fun nextPhase(phase: Float, elapsedMs: Long, speed: Float, maximumStepMs: Long): Float {
        val elapsed = elapsedMs.coerceIn(0L, maximumStepMs.coerceAtLeast(0L))
        val rate = qoreUnit(speed, QoreDefaultWaveSpeed) * (TwoPi / AquaPeriodMs)
        return ((phase + elapsed * rate) % TwoPi + TwoPi) % TwoPi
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
 * One app-level renderer, limited to 6–20 updates/s. No animation job when covered,
 * stopped, reduced-motion, hot, globally off, or replaced by a Look. Draw-only state
 * updates and one cached low-resolution texture avoid recomposing screens or drawing paths per frame.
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
    val phase = remember { mutableFloatStateOf(0f) }
    val palette = remember { mutableStateOf(target) }
    // Entering AMOLED must snap to black immediately; never crossfade through a bright screen.
    val amoled = appearance.mode == "amoled"
    // A static texture is useful even when motion is gated, but an explicit
    // ambient-waves-off or zero intensity always removes the texture entirely.
    val textureAlpha = QoreAquaPolicy.textureAlpha(
        if (appearance.ambientWaves) qoreUnit(appearance.waveIntensity, QoreDefaultWaveIntensity) else 0f,
        amoled, constrained = appearance.economy || saver || thermal >= 2,
    )
    val texture = if (textureAlpha > 0f) ImageBitmap.imageResource(R.drawable.qore_aqua_water) else null
    LaunchedEffect(target, plan, amoled) {
        if (!plan.animated || amoled) palette.value = target
        if (!plan.animated) return@LaunchedEffect
        val start = palette.value
        val startAt = SystemClock.elapsedRealtime()
        var last = startAt
        // At speed zero only a pending palette transition needs a ticker.
        while (isActive && (plan.waveSpeed > 0f || palette.value != target)) {
            delay(plan.frameIntervalMs)
            val now = SystemClock.elapsedRealtime()
            if (plan.waveSpeed > 0f) {
                phase.floatValue = QoreAmbientPolicy.nextPhase(
                    phase.floatValue, now - last, plan.waveSpeed, plan.frameIntervalMs * 2L,
                )
            }
            if (palette.value != target) {
                val f = QoreAmbientPolicy.fraction(now - startAt)
                palette.value = if (f >= 1f) target else blend(start, target, f * f * (3f - 2f * f))
            }
            last = now
        }
    }
    Box(modifier.drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        // Crop to fill once per layout and oversize just enough for very small
        // drifting reflections. No bitmap creation, sampling, shader or decoder
        // per frame. Fit is aspect-preserving for tablets and landscape too.
        val drawSize = texture?.let {
            val factor = maxOf(w / it.width, h / it.height) * QoreAquaPolicy.TextureOverscan
            IntSize((it.width * factor).roundToInt().coerceAtLeast(1),
                (it.height * factor).roundToInt().coerceAtLeast(1))
        }
        var lastPalette: QoreColors? = null
        var lastPaints: AmbientPaints? = null
        onDrawBehind {
            val current = if (amoled || !plan.animated) target else palette.value
            val paint = lastPaints?.takeIf { current == lastPalette } ?: paints(
                current, w, h, appearance.intensity, appearance.shade, amoled,
            ).also { lastPalette = current; lastPaints = it }
            if (amoled) drawRect(Color.Black) else paint.background?.let { drawRect(it) }
            if (texture != null && drawSize != null) {
                // Hold the last phase when the budget suspends motion; no catch-up jump.
                val angle = phase.floatValue
                val offset = IntOffset(
                    ((w - drawSize.width) / 2f + w * QoreAquaPolicy.DriftFraction * sin(angle)).roundToInt(),
                    ((h - drawSize.height) / 2f + h * QoreAquaPolicy.DriftFraction * sin(angle + .7f)).roundToInt(),
                )
                clipRect {
                    drawImage(texture, dstOffset = offset, dstSize = drawSize,
                        alpha = textureAlpha, colorFilter = paint.waterTint, filterQuality = FilterQuality.Low)
                }
            }
        }
    })
}
