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
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Pure policy. Speeds change caustic travel, not the refresh-rate cap. */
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
        // Zero speed holds a static pattern; only palette changes may animate.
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

/**
 * Clean-room, low-detail approximation of underwater caustics.
 * Two intersecting families of irregular closed contours, cached at layout size.
 * Wide faint strokes suggest diffused light and thin strokes suggest refracted light.
 */
private fun aquaContours(w: Float, h: Float, second: Boolean): Path = Path().apply {
    // Fixed number of independent organic cells. No per-frame tessellation or noise shader.
    val horizontal = if (second) -.08f else -.20f
    val vertical = if (second) -.05f else .04f
    repeat(QoreAquaPolicy.CellsPerFamily) { index ->
        val column = index % 2
        val row = index / 2
        val x = w * (horizontal + column * .66f + if (row % 2 == 0) 0f else .12f)
        val y = h * (vertical + row * .43f)
        val cw = w * .64f
        val ch = h * .43f
        val skew = if ((index + if (second) 1 else 0) % 2 == 0) .12f else -.12f
        moveTo(x + cw * .12f, y + ch * .18f)
        cubicTo(x + cw * .42f, y - ch * .06f, x + cw * .88f, y + ch * skew, x + cw * .94f, y + ch * .29f)
        cubicTo(x + cw * 1.08f, y + ch * .56f, x + cw * .69f, y + ch * .92f, x + cw * .51f, y + ch * .91f)
        cubicTo(x + cw * .22f, y + ch * 1.03f, x - cw * .08f, y + ch * .71f, x + cw * .04f, y + ch * .48f)
        cubicTo(x + cw * .12f, y + ch * .38f, x + cw * .04f, y + ch * .24f, x + cw * .12f, y + ch * .18f)
        close()
    }
}

private data class AmbientPaints(
    val background: Brush?, val primary: Brush?, val secondary: Brush?,
    val primaryHalo: Brush?, val secondaryHalo: Brush?,
)

private fun paints(
    colors: QoreColors, w: Float, h: Float, intensity: Float, shade: Float,
    strength: Float, amoled: Boolean,
): AmbientPaints {
    val shaded = lerp(colors.surface, Color.Black, shade * .72f)
    val background = if (amoled) null else Brush.linearGradient(
        listOf(lerp(shaded, colors.glow, intensity * .40f), shaded, Color.Black),
        start = Offset.Zero, end = Offset(w * .76f, h),
    )
    val alpha = QoreAquaPolicy.coreAlpha(strength, amoled)
    if (alpha <= 0f) return AmbientPaints(background, null, null, null, null)
    fun light(scale: Float, secondary: Boolean): Brush {
        val amount = alpha * scale
        val first = if (secondary) colors.glow else colors.accent
        val next = if (secondary) colors.accent else colors.gold
        return Brush.linearGradient(
            listOf(Color.Transparent, first.copy(alpha = amount),
                next.copy(alpha = amount * .72f), Color.Transparent),
            start = if (secondary) Offset(0f, h) else Offset.Zero,
            end = if (secondary) Offset(w, h * .15f) else Offset(w, h * .8f),
        )
    }
    return AmbientPaints(background, light(1f, false),
        if (amoled) null else light(.64f, true), light(.28f, false),
        if (amoled) null else light(.20f, true))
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
        // Keep the fixed brand-gold token in Original, not in the cover-driven caustics.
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
        val first = if (plan.waveStrength > 0f) aquaContours(w, h, false) else null
        val second = if (amoled || first == null) null else aquaContours(w, h, true)
        val coreStroke = Stroke(width = (minOf(w, h) * .004f).coerceIn(1f, 4f))
        val haloStroke = Stroke(width = (minOf(w, h) * .014f).coerceIn(2f, 14f))
        var lastPalette: QoreColors? = null
        var lastPaints: AmbientPaints? = null
        onDrawBehind {
            val current = if (amoled || !plan.animated) target else palette.value
            // Rebuild brushes only during palette changes, not while caustics drift.
            val paint = lastPaints?.takeIf { current == lastPalette } ?: paints(
                current, w, h, appearance.intensity, appearance.shade, plan.waveStrength, amoled,
            ).also { lastPalette = current; lastPaints = it }
            if (amoled) drawRect(Color.Black) else paint.background?.let { drawRect(it) }
            val primary = paint.primary
            val secondary = paint.secondary
            if (first != null && primary != null) {
                val angle = phase.floatValue
                clipRect {
                    translate(w * .045f * sin(angle), h * .032f * sin(angle + .7f)) {
                        paint.primaryHalo?.let { drawPath(first, it, style = haloStroke) }
                        drawPath(first, primary, style = coreStroke)
                    }
                    if (second != null && secondary != null) translate(w * -.035f * sin(angle + 1.8f), h * .028f * sin(angle + 2.1f)) {
                        paint.secondaryHalo?.let { drawPath(second, it, style = haloStroke) }
                        drawPath(second, secondary, style = coreStroke)
                    }
                }
            }
        }
    })
}
