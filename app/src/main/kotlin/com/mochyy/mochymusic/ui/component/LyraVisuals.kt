package com.mochyy.mochymusic.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import kotlinx.coroutines.delay

internal object LyraPalette {
    val ink = Color(0xFF102D22)
    val pale = Color(0xFFE1F6D0)
    val lime = Color(0xFFC5EF79)
    val panel = Brush.linearGradient(listOf(Color(0xE6103C29), Color(0xD413643A), Color(0xDF56531D)))
    val rim = Brush.linearGradient(listOf(Color(0xBDE3FFEB), Color(0x40306A43), Color(0xB8F2D46F)))
}
internal enum class LyraVisualState { Idle, Listening, Thinking, Speaking, Silent }

@Composable
internal fun LyraEmblem(state: LyraVisualState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(state) {
        val period = when (state) {
            LyraVisualState.Listening -> 850
            LyraVisualState.Thinking -> 560
            LyraVisualState.Speaking -> 360
            else -> 0
        }
        pulse.snapTo(0f)
        if (period > 0 && PlaybackWorkBudget.current(context).extraPrefetch) {
            while (true) {
                pulse.animateTo(1f, tween(period))
                pulse.animateTo(0f, tween(period))
                delay(90)
                if (!PlaybackWorkBudget.current(context).extraPrefetch) { pulse.snapTo(0f); break }
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val p = pulse.value
            val color = if (state == LyraVisualState.Silent) Color.LightGray else LyraPalette.lime
            drawCircle(color.copy(alpha = .10f + .22f * p), radius = size.minDimension * (.39f + .09f * p))
            if (state != LyraVisualState.Idle && state != LyraVisualState.Silent)
                drawCircle(color.copy(alpha = .30f * (1f - p)), radius = size.minDimension * (.41f + .07f * p), style = Stroke(1.5.dp.toPx()))
        }
        Image(painterResource(R.drawable.lyra_emblem), contentDescription = null,
            modifier = Modifier.fillMaxSize(.86f).scale(1f + pulse.value * .045f),
            alpha = if (state == LyraVisualState.Silent) .45f else 1f)
    }
}

@Composable
internal fun LyraHoldButton(state: LyraVisualState, enabled: Boolean, open: () -> Unit, toggle: () -> Unit, modifier: Modifier = Modifier) {
    val click by rememberUpdatedState(open)
    val longClick by rememberUpdatedState(toggle)
    val context = LocalContext.current
    val es = context.resources.configuration.locales[0].language == "es"
    val label = if (es) "Lyra. " + if (enabled) "Locutor activo" else "Locutor silenciado" else "Lyra. " + if (enabled) "DJ enabled" else "DJ muted"
    val toggleLabel = if (es) { if (enabled) "Silenciar anuncios" else "Activar anuncios" } else { if (enabled) "Mute announcements" else "Enable announcements" }
    var held by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(held) {
        progress.snapTo(0f)
        if (held) progress.animateTo(1f, tween(5000))
    }
    Box(modifier.clip(CircleShape).background(if (enabled) LyraPalette.panel else Brush.linearGradient(listOf(Color.DarkGray, LyraPalette.ink)))
        .border(1.dp, LyraPalette.rim, CircleShape)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                held = true
                try {
                    val up = withTimeoutOrNull(5000L) {
                        val release = waitForUpOrCancellation()
                        if (release != null) { release.consume(); true } else false
                    }
                    when (up) {
                        true -> click()
                        null -> { longClick(); held = false; waitForUpOrCancellation()?.consume() }
                        false -> Unit
                    }
                } finally { held = false }
            }
        }
        .semantics {
            role = Role.Button
            contentDescription = label
            onClick { click(); true }
            customActions = listOf(CustomAccessibilityAction(toggleLabel) { longClick(); true })
        }, contentAlignment = Alignment.Center) {
        LyraEmblem(state, Modifier.fillMaxSize().padding(3.dp))
        Canvas(Modifier.fillMaxSize()) {
            if (held) drawArc(LyraPalette.lime, -90f, 360f * progress.value, false,
                style = Stroke(3.dp.toPx()), size = Size(size.width, size.height))
        }
    }
}
