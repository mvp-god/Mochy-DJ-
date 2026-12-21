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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.utils.AppMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.sin

/** Provided by the one MainActivity backdrop; child pages must not start renderers. */
internal val LocalQoreAmbientHost = compositionLocalOf { false }

@Composable
internal fun qoreAmbientPageColor(fallback: Color): Color =
    if (LocalQoreAmbientHost.current) Color.Transparent else fallback

/** Pure policy. Speeds change wave travel, not the refresh-rate cap. */
internal object QoreAmbientPolicy {
    const val PaletteTransitionMs = 3000L
    private const val TwoPi = 6.2831855f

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
        // Zero speed holds a static wave; only palette changes may animate.
        return Plan(interval, if (eligible) strength else 0f, speed)
    }

    fun nextPhase(phase: Float, elapsedMs: Long, speed: Float, maximumStepMs: Long): Float {
        val elapsed = elapsedMs.coerceIn(0L, maximumStepMs.coerceAtLeast(0L))
        val rate = qoreUnit(speed, QoreDefaultWaveSpeed) * (TwoPi / 20_000f)
        return ((phase + elapsed * rate) % TwoPi + TwoPi) % TwoPi
    }

    fun fraction(elapsedMs: Long): Float =
        (elapsedMs.coerceIn(0L, PaletteTransitionMs).toFloat() / PaletteTransitionMs)
}

/** Immutable palette; the cached paths do not change when artwork colors crossfade. */
private fun blend(from: QoreColors, to: QoreColors, fraction: Float) = QoreColors(
    lerp(from.surface, to.surface, fraction),
    lerp(from.glow, to.glow, fraction),
    lerp(from.accent, to.accent, fraction),
    lerp(from.gold, to.gold, fraction),
)

private fun ribbon(w: Float, h: Float, second: Boolean): Path = Path().apply {
    if (!second) {
        moveTo(-w * .40f, h * .42f)
        cubicTo(w * .20f, h * .02f, w * .60f, h * .82f, w * 1.40f, h * .29f)
        lineTo(w * 1.40f, h * .43f)
        cubicTo(w * .63f, h * .93f, w * .16f, h * .16f, -w * .40f, h * .58f)
    } else {
        moveTo(-w * .40f, h * .76f)
        cubicTo(w * .22f, h * .35f, w * .65f, h * 1.06f, w * 1.40f, h * .65f)
        lineTo(w * 1.40f, h * .73f)
        cubicTo(w * .64f, h * 1.13f, w * .21f, h * .43f, -w * .40f, h * .83f)
    }
    close()
}

private data class AmbientPaints(val background: Brush?, val primary: Brush?, val secondary: Brush?)

private fun paints(
    colors: QoreColors, w: Float, h: Float, intensity: Float, shade: Float,
    strength: Float, amoled: Boolean,
): AmbientPaints {
    val shaded = lerp(colors.surface, Color.Black, shade * .72f)
    val background = if (amoled) null else Brush.linearGradient(
        listOf(lerp(shaded, colors.glow, intensity * .40f), shaded, Color.Black),
        start = Offset.Zero, end = Offset(w * .76f, h),
    )
    // AMOLED remains genuinely black except for very faint, localized accents.
    val alpha = if (amoled) .052f * strength else .16f * strength
    if (strength <= 0f) return AmbientPaints(background, null, null)
    val primary = Brush.linearGradient(
        listOf(Color.Transparent, colors.accent.copy(alpha = alpha),
            colors.gold.copy(alpha = alpha * .63f), Color.Transparent),
        start = Offset.Zero, end = Offset(w, h * .7f),
    )
    val secondary = Brush.linearGradient(
        listOf(Color.Transparent, colors.glow.copy(alpha = alpha * .68f),
            colors.accent.copy(alpha = alpha * .52f), Color.Transparent),
        start = Offset(0f, h), end = Offset(w, h * .3f),
    )
    return AmbientPaints(background, primary, secondary)
}

/**
 * One app-level renderer, limited to 6–20 updates/s. No animation job when covered,
 * stopped, reduced-motion, hot, globally off, or replaced by a Look. Draw-only state
 * updates and cached paths/brushes avoid recomposing screens or allocating paths per frame.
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
        // Keep the fixed brand-gold token in Original, not in the cover-driven waves.
        if (appearance.mode == "dynamic") colors.copy(gold = lerp(colors.accent, colors.glow, .35f)) else colors
    }
    val plan = QoreAmbientPolicy.plan(appearance, visible, AppMotion.enabled,
        AppMotion.durationScale.scaleFactor, thermal, saver, external)
    val phase = remember { mutableFloatStateOf(0f) }
    val palette = remember { mutableStateOf(target) }
    // Entering AMOLED must snap to black immediately; never crossfade through a bright screen.
    val amoled = appearance.mode == "amoled"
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
        val first = if (plan.waveStrength > 0f) ribbon(w, h, false) else null
        val second = if (amoled || first == null) null else ribbon(w, h, true)
        var lastPalette: QoreColors? = null
        var lastPaints: AmbientPaints? = null
        onDrawBehind {
            val current = if (amoled || !plan.animated) target else palette.value
            // Rebuild brushes only during palette changes, not while waves travel.
            val paint = lastPaints?.takeIf { current == lastPalette } ?: paints(
                current, w, h, appearance.intensity, appearance.shade, plan.waveStrength, amoled,
            ).also { lastPalette = current; lastPaints = it }
            if (amoled) drawRect(Color.Black) else paint.background?.let { drawRect(it) }
            val primary = paint.primary
            val secondary = paint.secondary
            if (first != null && primary != null) {
                val angle = phase.floatValue
                clipRect {
                    translate(w * .065f * sin(angle), h * .045f * sin(angle + .7f)) {
                        drawPath(first, primary)
                    }
                    if (second != null && secondary != null) translate(w * -.055f * sin(angle + 1.8f), h * .04f * sin(angle + 2.1f)) {
                        drawPath(second, secondary)
                    }
                }
            }
        }
    })
}
