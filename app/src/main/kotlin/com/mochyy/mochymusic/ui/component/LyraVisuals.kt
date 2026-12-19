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
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.graphics.Path
import com.mochyy.mochymusic.ui.utils.AppMotion
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.playback.dj.LyraSpeechMeter
import kotlin.math.sin
import kotlin.math.cos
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import kotlinx.coroutines.delay

/** Shared visual identity. Canvas artwork is original, sharp at every density and needs no bitmap. */
internal object LyraPalette {
    val ink = Color(0xFF10271F)
    val pale = Color(0xFFDDEBE2)
    val lime = Color(0xFFC0F36B)
    val panel = Brush.linearGradient(listOf(Color(0xE0142D26), Color(0xC8173929), Color(0xD02F3E24)))
    val rim = Brush.linearGradient(listOf(Color(0x66C5E4CE), Color(0x1F307D3E), Color(0x59E6BD4E)))
    fun colors(state: LyraVisualState): Pair<Color, Color> = when (state) {
        LyraVisualState.Idle -> Color(0xFF66C337) to Color(0xFFE6BD4E)
        LyraVisualState.Listening -> Color(0xFF7CDCA2) to lime
        LyraVisualState.Thinking -> lime to Color(0xFFE6BD4E)
        LyraVisualState.Speaking -> Color(0xFF66C337) to Color(0xFFE6BD4E)
        LyraVisualState.Silent -> Color(0xFF8C9B91) to Color(0xFFB2B9B3)
    }
}
internal enum class LyraVisualState { Idle, Listening, Thinking, Speaking, Silent }

/** Decorative activity is independent of measured audio; never use a phase as RMS. */
internal object LyraMotionPolicy {
    fun active(state: LyraVisualState): Boolean =
        state == LyraVisualState.Listening || state == LyraVisualState.Thinking || state == LyraVisualState.Speaking

    fun mayAnimate(state: LyraVisualState, foreground: Boolean, visible: Boolean, economy: Boolean, scale: Float): Boolean =
        active(state) && foreground && visible && !economy && scale.isFinite() && scale > 0f

    fun periodMs(state: LyraVisualState, preparing: Boolean, scale: Float): Long {
        val duration = when (state) {
            LyraVisualState.Listening -> 2400L
            LyraVisualState.Speaking -> 2800L
            LyraVisualState.Thinking -> if (preparing) 1800L else 1600L
            else -> 2400L
        }
        return (duration * (if (scale.isFinite()) scale.coerceIn(.25f, 4f) else 1f)).toLong()
    }

    // Battery saver / moderate thermal status reduces decoration, rather than making a live state
    // indistinguishable from idle. Severe status pauses the decorative clock until recovery.
    fun frameIntervalMs(immersive: Boolean, fullBudget: Boolean, severe: Boolean): Long = when {
        severe -> 1000L
        !fullBudget -> 83L
        immersive -> 17L
        else -> 33L
    }

    fun freshMeter(now: Long, sampledAt: Long): Boolean = sampledAt > 0L && now >= sampledAt && now - sampledAt <= 320L
}

@Composable
internal fun LyraEmblem(
    state: LyraVisualState,
    modifier: Modifier = Modifier,
    microphoneLevel: Float? = null,
    preparing: Boolean = false,
    visible: Boolean = true,
) {
    val context = LocalContext.current
    val motion = AppMotion.durationScale.scaleFactor
    val appearance = LocalQoreAppearance.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val canAnimate = LyraMotionPolicy.mayAnimate(state, foreground, visible, appearance.economy, motion)
    val voiceState = state == LyraVisualState.Listening || state == LyraVisualState.Speaking
    // Fish/PCM can provide a true envelope. TTS and some routes cannot; those still have a
    // visible activity orbit, never a made-up audio waveform. Collect only when displayed.
    val speechLevel = if (state == LyraVisualState.Speaking && canAnimate) LyraSpeechMeter.level.collectAsState().value else null
    val reactive = if (!canAnimate) null else when (state) {
        LyraVisualState.Listening -> microphoneLevel
        LyraVisualState.Speaking -> speechLevel
        else -> null
    }
    val amplitude = androidx.compose.animation.core.animateFloatAsState(
        targetValue = LyraWavePolicy.amplitude(state.name, reactive),
        animationSpec = if (canAnimate) tween(85) else snap(), label = "Lyra envelope"
    )
    var phase by remember { mutableFloatStateOf(0f) }
    var rich by remember { mutableStateOf(false) }
    LaunchedEffect(state, preparing, canAnimate, motion, appearance.immersive) {
        phase = 0f
        rich = false
        if (!canAnimate) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        val period = LyraMotionPolicy.periodMs(state, preparing, motion)
        var refreshAt = start
        var fullBudget = false
        var severe = false
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (now >= refreshAt) {
                val budget = PlaybackWorkBudget.current(context)
                // The shared cache marks severe thermal pressure by disabling even bounded studio
                // searches. Recheck once per second so visible Lyra recovers automatically.
                fullBudget = budget.extraPrefetch
                severe = budget.studioSearches == 0
                rich = fullBudget && !severe
                refreshAt = now + 1000L
            }
            phase = if (severe) 0f else ((now - start).coerceAtLeast(0L) % period).toFloat() / period
            delay(LyraMotionPolicy.frameIntervalMs(appearance.immersive, fullBudget, severe))
        }
    }
    val colors = LyraPalette.colors(state)
    val tint = remember(colors) { Brush.horizontalGradient(listOf(colors.first, colors.second)) }
    Canvas(modifier) {
        val min = size.minDimension
        if (min <= 0f) return@Canvas
        val mid = Offset(size.width * .5f, size.height * .5f)
        val activity = LyraMotionPolicy.active(state)
        // The ring is a status indicator, not an audio level. Listening/announcing remain visibly
        // alive even on recognizers without RMS callbacks or Android TTS without PCM data.
        if (activity) {
            val turn = if (canAnimate) phase * 360f else 0f
            val diameter = min * if (state == LyraVisualState.Thinking) .72f else .84f
            val origin = Offset(mid.x - diameter / 2f, mid.y - diameter / 2f)
            val bounds = Size(diameter, diameter)
            val ring = Stroke(width = (min * .032f).coerceAtLeast(1f), cap = StrokeCap.Round)
            drawCircle(colors.first.copy(alpha = .16f), radius = diameter / 2f, center = mid, style = ring)
            val sweep = when {
                state == LyraVisualState.Thinking -> if (preparing) 112f else 78f
                state == LyraVisualState.Listening -> 74f
                else -> 104f
            }
            val angle = if (state == LyraVisualState.Speaking) -90f - turn else -90f + turn
            drawArc(colors.first, angle, sweep, false, topLeft = origin, size = bounds, style = ring)
            drawArc(colors.second.copy(alpha = .86f), angle + 180f, if (preparing) 66f else 32f, false,
                topLeft = origin, size = bounds, style = ring)
            if (canAnimate && rich) {
                val radians = (angle + sweep) * PI / 180.0
                val dot = Offset(mid.x + diameter / 2f * cos(radians).toFloat(),
                    mid.y + diameter / 2f * sin(radians).toFloat())
                drawCircle(colors.second.copy(alpha = .20f), radius = min * .062f, center = dot)
                drawCircle(colors.second, radius = min * .024f, center = dot)
            }
        }
        if (state == LyraVisualState.Thinking) {
            // Three illuminated nodes communicate indeterminate work, not fake percent/progress.
            for (i in 0..2) {
                val pulse = if (canAnimate) (.62f + .38f * cos((phase - i / 3f) * 2.0 * PI).toFloat()) else .72f
                val center = Offset(mid.x + (i - 1) * min * .14f, mid.y)
                drawCircle(if (preparing) colors.second.copy(alpha = pulse) else colors.first.copy(alpha = pulse),
                    radius = min * .035f, center = center)
            }
            return@Canvas
        }
        val left = size.width * if (voiceState) .17f else .10f
        val span = size.width * if (voiceState) .66f else .80f
        // The wave itself remains flat when the true signal is absent, invalid, stale or disabled.
        // The status orbit, not surrogate audio samples, provides the movement in that case.
        val signalPresent = reactive?.let { it.isFinite() && it > 0f } == true
        val height = size.height * when {
            voiceState && !signalPresent -> 0f
            !canAnimate -> LyraWavePolicy.amplitude(state.name, null)
            else -> amplitude.value
        }
        val layers = when {
            height <= 0f || state == LyraVisualState.Silent -> 1
            rich && voiceState -> 3
            else -> 2
        }
        for (layer in 0 until layers) {
            val path = Path()
            for (i in 0..48) {
                val u = i / 48f
                val envelope = sin(PI * u).toFloat().let { it * it }
                val phaseOffset = layer * .38
                val wave = sin(2.0 * PI * (u * 1.35) + phaseOffset) * .86 +
                    sin(2.0 * PI * (u * 2.2) + phaseOffset) * .14
                val x = left + span * u
                val y = mid.y + height * envelope * wave.toFloat() * (1f - layer * .12f)
                if (i == 0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            drawPath(path, tint, alpha = if (layer == 0) 1f else if (layer == 1) .30f else .14f,
                style = Stroke(width = (min * if (layer == 0) .043f else .024f).coerceAtLeast(1f), cap = StrokeCap.Round))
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
    microphoneLevel: Float? = null, onDrag: ((Offset) -> Unit)? = null, onDragEnd: (() -> Unit)? = null, opacity: Float = 1f,
    preparing: Boolean = false, visualVisible: Boolean = true) {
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
    Box(modifier.clip(CircleShape).background(Brush.linearGradient(if (enabled) listOf(Color(0xFF16382B).copy(alpha = opacity), Color(0xFF314429).copy(alpha = opacity)) else listOf(Color(0xFF29332F).copy(alpha = opacity), LyraPalette.ink.copy(alpha = opacity))))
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
        LyraEmblem(state, Modifier.fillMaxSize().padding(4.dp), microphoneLevel, preparing = preparing, visible = visualVisible)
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
