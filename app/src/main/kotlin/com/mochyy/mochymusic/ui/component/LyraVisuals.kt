package com.mochyy.mochymusic.ui.component

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.animation.core.LinearEasing
import com.mochyy.mochymusic.ui.utils.AppMotion
import com.mochyy.mochymusic.playback.dj.LyraSpeechMeter
import kotlin.math.sin
import kotlin.math.PI
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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

/** Shared visual identity. Canvas artwork is original, sharp at every density and needs no bitmap. */
internal object LyraPalette {
    val ink = Color(0xFF101F1B)
    val pale = Color(0xFFE3F3DE)
    val lime = Color(0xFFCBEA7C)
    val panel = Brush.linearGradient(listOf(Color(0xDB142820), Color(0xC6274B36), Color(0xC93C452A)))
    val rim = Brush.linearGradient(listOf(Color(0xA6D3EEC5), Color(0x302C6746), Color(0x85E3D67D)))
    fun colors(state: LyraVisualState): Pair<Color, Color> = when (state) {
        LyraVisualState.Idle -> Color(0xFF99CC77) to Color(0xFFE6DB88)
        LyraVisualState.Listening -> Color(0xFF47DDB2) to Color(0xFFB9E97C)
        LyraVisualState.Thinking -> Color(0xFFA2C878) to Color(0xFFF1CB75)
        LyraVisualState.Speaking -> Color(0xFF65D6A5) to Color(0xFFD7ED84)
        LyraVisualState.Silent -> Color(0xFF818B85) to Color(0xFFB2B9B3)
    }
}
internal enum class LyraVisualState { Idle, Listening, Thinking, Speaking, Silent }

@Composable
internal fun LyraEmblem(state: LyraVisualState, modifier: Modifier = Modifier, microphoneLevel: Float? = null) {
    val context = LocalContext.current
    val motion = AppMotion.durationScale.scaleFactor
    val speechLevel = if (state == LyraVisualState.Speaking && motion > 0f) LyraSpeechMeter.level.collectAsState().value else null
    val phase = remember { Animatable(0f) }
    val reactive = when (state) {
        LyraVisualState.Listening -> microphoneLevel
        LyraVisualState.Speaking -> speechLevel
        else -> null
    }
    val amplitude = androidx.compose.animation.core.animateFloatAsState(
        targetValue = LyraWavePolicy.amplitude(state.name, reactive), animationSpec = tween(110), label = "Lyra envelope"
    )
    LaunchedEffect(state, motion) {
        phase.snapTo(0f)
        if (state == LyraVisualState.Idle && motion > 0f && PlaybackWorkBudget.current(context).extraPrefetch) {
            phase.animateTo(1f,tween(2300,easing = LinearEasing))
            phase.snapTo(0f)
        }
        if (state !in setOf(LyraVisualState.Idle, LyraVisualState.Silent) && motion > 0f && PlaybackWorkBudget.current(context).extraPrefetch) {
            while (PlaybackWorkBudget.current(context).extraPrefetch) {
                phase.animateTo(1f, tween(if (state == LyraVisualState.Thinking) 2300 else 1750, easing = LinearEasing))
                phase.snapTo(0f)
            }
        }
    }
    val colors = LyraPalette.colors(state)
    Canvas(modifier) {
        val center = size.height * .5f
        val left = size.width * .10f
        val span = size.width * .80f
        val height = size.height * (if (motion == 0f) LyraWavePolicy.amplitude(state.name, null) else amplitude.value)
        val t = phase.value * 2.0 * PI
        val tint = Brush.horizontalGradient(listOf(colors.first, colors.second))
        for (layer in 0..2) {
            val path = Path()
            for (i in 0..48) {
                val u = i / 48f
                val envelope = sin(PI * u).toFloat().let { it * it }
                val phaseOffset = layer * .52
                val wave = sin(2.0 * PI * (u * 2.05) - t + phaseOffset) * .72 +
                    sin(2.0 * PI * (u * 3.0) + t * .55 + phaseOffset) * .28
                val x = left + span * u
                val y = center + height * envelope * wave.toFloat() * (1f - layer * .12f)
                if (i == 0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            drawPath(path, tint, alpha = if (layer == 0) 1f else if (layer == 1) .36f else .18f,
                style = Stroke(width = (size.minDimension * if (layer == 0) .043f else .026f).coerceAtLeast(1f), cap = StrokeCap.Round))
        }
    }
}

/** Local, original UI confirmation clips; never request focus or modify the music gain. */
private class LyraToggleFeedback(private val context: Context) {
    private val ready = mutableSetOf<Int>()
    private val pool = runCatching {
        SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build().also { it.setOnLoadCompleteListener { _, sound, status -> if (status == 0) ready.add(sound) } }
    }.getOrNull()
    private val on = runCatching { pool?.load(context, R.raw.lyra_toggle_on, 1) ?: 0 }.getOrDefault(0)
    private val off = runCatching { pool?.load(context, R.raw.lyra_toggle_off, 1) ?: 0 }.getOrDefault(0)

    fun confirm(enabled: Boolean, view: View) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
        val id = if (enabled) on else off
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (view.isSoundEffectsEnabled && Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) == 1 &&
                audio.ringerMode == AudioManager.RINGER_MODE_NORMAL && id in ready) {
                pool?.play(id, .22f, .22f, 1, 0, 1f)
            }
        }
    }

    fun close() { pool?.release(); ready.clear() }
}

@Composable
internal fun LyraHoldButton(state: LyraVisualState, enabled: Boolean, open: () -> Unit, toggle: () -> Unit, modifier: Modifier = Modifier,
    microphoneLevel: Float? = null, onDrag: ((Offset) -> Unit)? = null, onDragEnd: (() -> Unit)? = null, opacity: Float = 1f) {
    val click by rememberUpdatedState(open)
    val drag by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val context = LocalContext.current
    val view = LocalView.current
    val feedback = remember(context) { LyraToggleFeedback(context.applicationContext) }
    DisposableEffect(feedback) { onDispose { feedback.close() } }
    val es = context.resources.configuration.locales[0].language == "es"
    val label = if (es) "Lyra. " + if (enabled) "Locutor activo" else "Locutor silenciado" else "Lyra. " + if (enabled) "DJ enabled" else "DJ muted"
    val toggleLabel = if (es) { if (enabled) "Silenciar anuncios" else "Activar anuncios" } else { if (enabled) "Mute announcements" else "Enable announcements" }
    var held by remember { mutableStateOf(false) }
    var pressedAt by remember { mutableLongStateOf(0L) }
    var progress by remember { mutableFloatStateOf(0f) }
    var confirmVersion by remember { mutableIntStateOf(0) }
    var confirmEnabled by remember { mutableStateOf(enabled) }
    var confirming by remember { mutableStateOf(false) }
    val longClick by rememberUpdatedState<() -> Unit> {
        val next = !enabled
        toggle()
        confirmEnabled = next
        confirming = true
        confirmVersion++
        feedback.confirm(next, view)
    }
    LaunchedEffect(held) {
        progress = 0f
        while (held) {
            progress = LyraHoldPolicy.progress(SystemClock.elapsedRealtime() - pressedAt)
            if (progress >= 1f) break
            delay(33L)
        }
    }
    LaunchedEffect(confirmVersion) {
        if (confirmVersion != 0) {
            delay(500L)
            confirming = false
        }
    }
    Box(modifier.clip(CircleShape).background(Brush.linearGradient(if (enabled) listOf(Color(0xFF173128).copy(alpha = opacity), Color(0xFF3A492C).copy(alpha = opacity)) else listOf(Color(0xFF29332F).copy(alpha = opacity), LyraPalette.ink.copy(alpha = opacity))))
        .border(1.dp, LyraPalette.rim, CircleShape)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pressedAt = SystemClock.elapsedRealtime()
                held = true
                try {
                    var distance = Offset.Zero
                    var dragging = false
                    var released = false
                    val result = withTimeoutOrNull(LyraHoldPolicy.DURATION_MS) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.changes.any { it.id != down.id && it.pressed }) break
                            if (!change.pressed) { released = true; change.consume(); break }
                            if (change.isConsumed) break
                            val delta = change.positionChange()
                            distance += delta
                            if (drag != null && LyraFloatingPolicy.isDrag(distance.x, distance.y, viewConfiguration.touchSlop)) {
                                dragging = true; held = false; change.consume(); drag?.invoke(distance); break
                            }
                            change.consume()
                        }
                        true
                    }
                    if (dragging) {
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed || change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                                val delta = change.positionChange()
                                change.consume()
                                drag?.invoke(delta)
                            }
                        } finally { dragEnd?.invoke() }
                    } else if (result == null && LyraFloatingPolicy.isHold(distance.x, distance.y, viewConfiguration.touchSlop)) {
                        held = false
                        longClick()
                        waitForUpOrCancellation()?.consume()
                    } else if (released && LyraFloatingPolicy.isHold(distance.x, distance.y, viewConfiguration.touchSlop)) {
                        click()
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
        LyraEmblem(state, Modifier.fillMaxSize().padding(4.dp), microphoneLevel)
        Canvas(Modifier.fillMaxSize()) {
            val inset = 2.dp.toPx()
            if (held || confirming) {
                val tint = if (confirming && !confirmEnabled) Color.LightGray else LyraPalette.lime
                if (confirming) drawCircle(tint.copy(alpha = .20f), radius = size.minDimension / 2f - inset)
                drawArc(tint, -90f, if (confirming) 360f else 360f * progress, false,
                    topLeft = Offset(inset, inset), size = Size(size.width - 2f * inset, size.height - 2f * inset),
                    style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
