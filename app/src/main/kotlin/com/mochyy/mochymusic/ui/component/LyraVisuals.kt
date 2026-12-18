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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
internal fun LyraHoldButton(state: LyraVisualState, enabled: Boolean, open: () -> Unit, toggle: () -> Unit, modifier: Modifier = Modifier) {
    val click by rememberUpdatedState(open)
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
    Box(modifier.clip(CircleShape).background(if (enabled) LyraPalette.panel else Brush.linearGradient(listOf(Color.DarkGray, LyraPalette.ink)))
        .border(1.dp, LyraPalette.rim, CircleShape)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pressedAt = SystemClock.elapsedRealtime()
                held = true
                try {
                    val up = withTimeoutOrNull(LyraHoldPolicy.DURATION_MS) {
                        val release = waitForUpOrCancellation()
                        if (release != null) { release.consume(); true } else false
                    }
                    when (up) {
                        true -> click()
                        null -> { held = false; longClick(); waitForUpOrCancellation()?.consume() }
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
