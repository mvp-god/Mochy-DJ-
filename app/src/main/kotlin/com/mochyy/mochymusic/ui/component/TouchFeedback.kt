// TouchFeedback.kt

package com.mochyy.mochymusic.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.ui.theme.LookTheme
import com.mochyy.mochymusic.ui.theme.flickerOf
import com.mochyy.mochymusic.ui.theme.QoreGlassPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A transient glass reflection. No pointer input, no backdrop recording and no idle clock. */
internal val LocalQoreAquaTouch = staticCompositionLocalOf { false }

internal val QoreAquaTouch = AquaTouchIndication(showFocus = true)

internal data class AquaTouchIndication(private val showFocus: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        AquaTouchNode(interactionSource, showFocus)
}

private class AquaReflection {
    private val progress = Animatable(1f)
    private var mask: Path? = null
    private var radius = 0f
    private var location by mutableStateOf(Offset.Unspecified)
    private var pulse: Job? = null
    private var lastLocation = Offset.Unspecified
    private var lastSize = Size.Zero
    private var reflection: Brush? = null

    fun press(scope: CoroutineScope, position: Offset) {
        location = position
        pulse?.cancel()
        pulse = scope.launch {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(QoreGlassPolicy.AquaTouchDuration, easing = LinearEasing))
        }
    }

    fun draw(scope: ContentDrawScope) = with(scope) {
        val t = progress.value
        if (t >= 1f || size.minDimension <= 0f) return@with
        val point = if (location != Offset.Unspecified && location.x.isFinite() && location.y.isFinite()) {
            Offset(location.x.coerceIn(0f, size.width), location.y.coerceIn(0f, size.height))
        } else center
        if (lastLocation != point || lastSize != size || reflection == null) {
            lastLocation = point
            lastSize = size
            val corner = CornerRadius(minOf(size.minDimension / 2f, 24.dp.toPx()))
            mask = Path().apply { addRoundRect(RoundRect(0f, 0f, lastSize.width, lastSize.height, corner)) }
            // A bright moving crest with a darker trough stays visible on light and dark artwork.
            radius = (size.minDimension * 1.25f).coerceIn(1f, 120.dp.toPx())
            reflection = Brush.radialGradient(
                0f to Color.White.copy(alpha = .14f),
                .42f to Color.Transparent,
                .61f to Color.Black.copy(alpha = .14f),
                .72f to Color.White.copy(alpha = .34f),
                .82f to Color.White.copy(alpha = .09f),
                1f to Color.Transparent,
                center = point,
                radius = radius,
            )
        }
        val brush = reflection ?: return@with
        val clip = mask ?: return@with
        clipPath(clip) {
            scale(QoreGlassPolicy.aquaWaveScale(t), pivot = point) {
                drawCircle(brush, radius = radius, center = point, alpha = QoreGlassPolicy.aquaWaveAlpha(t))
            }
        }
    }
}

private class AquaTouchNode(
    private val source: InteractionSource,
    private val showFocus: Boolean,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val reflection = AquaReflection()
    private val focusStrength = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> if (currentValueOf(LocalQoreAquaTouch)) {
                        reflection.press(coroutineScope, interaction.pressPosition)
                    }
                    is FocusInteraction.Focus -> if (showFocus) launch { focusStrength.animateTo(1f, tween(120)) }
                    is FocusInteraction.Unfocus -> if (showFocus) launch { focusStrength.animateTo(0f, tween(200)) }
                    else -> Unit
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (currentValueOf(LocalQoreAquaTouch)) reflection.draw(this)
        val focus = focusStrength.value
        val stroke = RemoteFocusStroke.toPx()
        if (focus > 0f && size.minDimension > stroke) {
            val corner = CornerRadius(minOf(size.minDimension / 2f, RemoteFocusCorner.toPx()))
            drawRoundRect(color = Color.White.copy(alpha = .16f * focus), cornerRadius = corner)
            drawRoundRect(color = Color.White.copy(alpha = .85f * focus),
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = corner, style = Stroke(stroke))
        }
    }
}

/** the pressed row from the Figma: #1E1E1E on the black pages, and the same lift on any darker colour */
val HighlightColor = Color.White.copy(alpha = 0.12f)

// a soft rounded box that fades in behind whatever is pressed in place of material's square ripple, darwn under the content so nothing gets clipped and it can spill past the bounds or sit inside them so a card or row gets some room around it
@Immutable
class RoundedHighlight(
    private val cornerRadius: Dp,
    private val spillX: Dp = 0.dp,
    private val spillY: Dp = 0.dp,
    private val color: Color = HighlightColor,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        RoundedHighlightNode(interactionSource, cornerRadius, spillX, spillY, color)

    override fun equals(other: Any?): Boolean =
        other is RoundedHighlight &&
            other.cornerRadius == cornerRadius &&
            other.spillX == spillX &&
            other.spillY == spillY &&
            other.color == color

    override fun hashCode(): Int {
        var result = cornerRadius.hashCode()
        result = 31 * result + spillX.hashCode()
        result = 31 * result + spillY.hashCode()
        result = 31 * result + color.hashCode()
        return result
    }
}

private class RoundedHighlightNode(
    private val interactionSource: InteractionSource,
    private val cornerRadius: Dp,
    private val spillX: Dp,
    private val spillY: Dp,
    private val color: Color,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val aqua = AquaReflection()
    private val strength = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            val presses = ArrayList<PressInteraction.Press>()
            var focused = false
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        if (currentValueOf(LocalQoreAquaTouch)) {
                            aqua.press(coroutineScope, interaction.pressPosition)
                            return@collect
                        }
                        presses.add(interaction)
                    }
                    is PressInteraction.Release -> if (!presses.remove(interaction.press)) return@collect
                    is PressInteraction.Cancel -> if (!presses.remove(interaction.press)) return@collect
                    // the tv remote resting on it keeps the box lit, so people can see where they are
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    else -> return@collect
                }
                if (presses.isNotEmpty() || focused) {
                    launch { strength.animateTo(1f, tween(90)) }
                } else {
                    launch {
                        // a quick tap lets go before the box has shown at all, so flash it first
                        if (strength.value < 1f) strength.animateTo(1f, tween(70))
                        strength.animateTo(0f, tween(340))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val s = strength.value
        if (s > 0f) {
            val dx = spillX.toPx()
            val dy = spillY.toPx()
            val flash = if (LookTheme.flickerPress) LookTheme.press else null
            if (flash != null) {
                // a look theme's tap: a square flash in its own colour that catches and drops like an old screen on the way in and out
                drawRect(
                    color = flash.copy(alpha = FlickerFlashAlpha * flickerOf(s)),
                    topLeft = Offset(-dx, -dy),
                    size = Size(size.width + dx * 2f, size.height + dy * 2f),
                )
            } else {
                drawRoundRect(
                    color = color.copy(alpha = color.alpha * s),
                    topLeft = Offset(-dx, -dy),
                    size = Size(size.width + dx * 2f, size.height + dy * 2f),
                    cornerRadius = CornerRadius(cornerRadius.toPx()),
                )
            }
        }
        drawContent()
        if (currentValueOf(LocalQoreAquaTouch)) aqua.draw(this)
    }
}

// strong enough to read as the screen lighting up under the finger, faint enough that the words stay readable
private const val FlickerFlashAlpha = 0.34f

/** the highlight every plain tap gets while a look's theme flickers them, mochy's own rows already flicker through [RoundedHighlight] */
val FlickerTap: IndicationNodeFactory = RoundedHighlight(cornerRadius = 0.dp)

/** a soft wash and a thin outline on whatever the tv remote rests on, fingers never focus so phones never see it */
object RemoteFocus : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = AquaTouchNode(interactionSource, showFocus = true)

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = javaClass.hashCode()
}

private val RemoteFocusCorner = 20.dp
private val RemoteFocusStroke = 2.dp

/** a backdrop that still catches taps but never takes the tv remote's focus, or it swallows the first press */
fun Modifier.backdropClick(onClick: () -> Unit = {}): Modifier =
    focusProperties { canFocus = false }.clickable(interactionSource = null, indication = null, onClick = onClick)

// squishes under the finger and springs back with a little overshoot, a quick tap inside a list reports its press and release together so the release plays the squish first when it never showed
@Composable
fun Modifier.pressBounce(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.88f,
): Modifier {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interactionSource, pressedScale) {
        var pressed = 0
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    pressed++
                    launch { scale.animateTo(pressedScale, spring(dampingRatio = 1f, stiffness = 1600f)) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    pressed = (pressed - 1).coerceAtLeast(0)
                    if (pressed == 0) {
                        launch {
                            if (scale.value > pressedScale + 0.03f) scale.animateTo(pressedScale, tween(70))
                            scale.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 520f))
                        }
                    }
                }
            }
        }
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}
