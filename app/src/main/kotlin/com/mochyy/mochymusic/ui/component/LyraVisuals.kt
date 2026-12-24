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
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.positionChange
import com.mochyy.mochymusic.ui.utils.AppMotion
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.playback.dj.LyraSpeechMeter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
        LyraVisualState.Searching -> Color(0xFF75D2C5) to lime
        LyraVisualState.Generating -> Color(0xFFE6BD4E) to Color(0xFFB2DC8C)
        LyraVisualState.Confirmed -> Color(0xFFD6FFB2) to lime
        LyraVisualState.Finished -> Color(0xFF95E6AA) to Color(0xFFB0BFB5)
        LyraVisualState.Error -> Color(0xFFF8BB83) to Color(0xFFF0A67C)
        LyraVisualState.Speaking -> Color(0xFF66C337) to Color(0xFFE6BD4E)
        LyraVisualState.Ready -> Color(0xFF95E6AA) to Color(0xFFE6BD4E)
        LyraVisualState.Silent -> Color(0xFF8C9B91) to Color(0xFFB2B9B3)
    }
}
internal enum class LyraVisualState { Idle, Listening, Thinking, Searching, Generating, Speaking, Ready, Confirmed, Finished, Error, Silent;
    val terminal: Boolean get() = this == Confirmed || this == Finished || this == Error
}

internal object LyraActivityPolicy {
    fun visual(capturing: Boolean, decoding: Boolean, speaking: Boolean, fmEnabled: Boolean,
               searching: Boolean, preparing: Boolean, ready: Boolean,
               generating: Boolean = false, feedback: LyraVisualState? = null): LyraVisualState = when {
        capturing && decoding -> LyraVisualState.Thinking
        capturing -> LyraVisualState.Listening
        speaking && fmEnabled -> LyraVisualState.Speaking
        generating -> LyraVisualState.Generating
        searching -> LyraVisualState.Searching
        preparing -> LyraVisualState.Thinking
        ready -> LyraVisualState.Ready
        feedback?.terminal == true -> requireNotNull(feedback)
        !fmEnabled -> LyraVisualState.Silent
        else -> LyraVisualState.Idle
    }
}

/** Decorative activity is independent of measured audio; never use a phase as RMS. */
internal object LyraMotionPolicy {
    fun active(state: LyraVisualState): Boolean =
        state == LyraVisualState.Listening || state == LyraVisualState.Thinking || state == LyraVisualState.Searching ||
            state == LyraVisualState.Generating || state == LyraVisualState.Speaking

    fun mayAnimate(state: LyraVisualState, foreground: Boolean, visible: Boolean, economy: Boolean, scale: Float, motionEnabled: Boolean = true): Boolean =
        active(state) && foreground && visible && !economy && motionEnabled && scale.isFinite() && scale > 0f

    fun periodMs(state: LyraVisualState, preparing: Boolean, scale: Float): Long {
        val duration = when (state) {
            LyraVisualState.Listening -> 2400L
            LyraVisualState.Speaking -> 2800L
            LyraVisualState.Thinking -> if (preparing) 1800L else 1600L
            LyraVisualState.Searching -> 2100L
            LyraVisualState.Generating -> 2600L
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

/**
 * Seven-bar mark shared by Home, request dialog, session window and floating control.
 * A single RMS measurement is an envelope, not a spectrum: bar geometry is fixed and
 * the envelope expands its silhouette. Indeterminate activity changes only the tint
 * and a status arc, not the height of the bars. Known speech position drives the progress arc.
 */
internal object LyraBarPolicy {
    const val count = 7
    private val idleMark = floatArrayOf(.16f, .27f, .38f, .51f, .38f, .27f, .16f)
    private val envelopeWeights = floatArrayOf(.33f, .55f, .78f, 1f, .78f, .55f, .33f)

    fun measuredLevel(level: Float?): Float =
        level?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

    fun height(state: LyraVisualState, index: Int, envelope: Float, preparing: Boolean = false): Float {
        val i = index.coerceIn(0, count - 1)
        val level = measuredLevel(envelope)
        return when (state) {
            LyraVisualState.Idle -> idleMark[i]
            LyraVisualState.Listening -> .11f + .48f * envelopeWeights[i] * level
            LyraVisualState.Speaking -> .14f + .46f * envelopeWeights[i] * level
            LyraVisualState.Thinking -> if (preparing) .18f + .25f * envelopeWeights[i] else .24f
            LyraVisualState.Ready, LyraVisualState.Confirmed -> .23f + .28f * envelopeWeights[i]
            LyraVisualState.Searching -> .18f + .17f * envelopeWeights[i]
            LyraVisualState.Generating -> .20f + .32f * envelopeWeights[i]
            LyraVisualState.Finished -> idleMark[i] * .85f
            LyraVisualState.Error -> .18f
            LyraVisualState.Silent -> .11f
        }
    }

    fun opacity(state: LyraVisualState, index: Int, phase: Float, animated: Boolean, preparing: Boolean): Float {
        if (state == LyraVisualState.Silent) return .65f
        if (!animated || !LyraMotionPolicy.active(state)) return .94f
        val u = if (phase.isFinite()) phase.coerceIn(0f, 1f) else 0f
        val i = index.coerceIn(0, count - 1)
        val offset = when (state) {
            LyraVisualState.Listening -> kotlin.math.abs(i - 3) * .10f
            LyraVisualState.Speaking -> (count - 1 - i) * .12f
            else -> i * if (preparing) .095f else .14f
        }
        // A moving highlight indicates application activity: never derive amplitude from phase.
        return .66f + .34f * (.5f + .5f * kotlin.math.cos((u - offset) * 2.0 * kotlin.math.PI).toFloat())
    }
}

/**
 * A translucent, dimensional nucleus, independent from the protected Liquid Glass renderer.
 * The same layered light and sheen are drawn inside the original compact, card and dialog bounds.
 * Only a measured voice level may expand or brighten the speaking nucleus.
 */
private fun DrawScope.drawCrystalNucleus(mid: Offset, min: Float, tint: Brush, color: Color, pulse: Float = 0f) {
    val amount = LyraBarPolicy.measuredLevel(pulse)
    val radius = min * (.36f + .06f * amount)
    drawCircle(Color(0xFF10271F).copy(alpha = .36f), radius = radius, center = mid)
    drawCircle(tint, radius = radius, center = mid, alpha = .24f + amount * .52f)
    drawCircle(color.copy(alpha = .25f + amount * .28f), radius = radius, center = mid,
        style = Stroke((min * .018f).coerceAtLeast(.7f)))
    val sheen = Offset(mid.x - radius * .24f, mid.y - radius * .42f)
    drawOval(Color.White.copy(alpha = .22f + amount * .25f),
        topLeft = Offset(sheen.x - radius * .35f, sheen.y - radius * .10f),
        size = Size(radius * .70f, radius * .20f))
}

/**
 * The original seven-bar voice envelope is drawn over a localized crystal flash.
 * All surfaces use the same emblem and existing speech-meter flow, only while visible.
 * A silent or unavailable sample leaves a static mark, never a decorative speaking clock.
 */
@Composable
private fun LyraSpeakingGlow(modifier: Modifier, visible: Boolean) {
    val appearance = LocalQoreAppearance.current
    val scale = AppMotion.durationScale.scaleFactor
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var onScreen by remember { mutableStateOf(false) }
    val eligible = LyraGlowPolicy.mayObserve(lifecycle.isAtLeast(Lifecycle.State.STARTED),
        visible && onScreen, appearance.economy, appearance.motion, scale)
    val context = LocalContext.current
    var budget by remember { mutableStateOf<PlaybackWorkBudget.Budget?>(null) }
    LaunchedEffect(eligible, context) {
        budget = null
        while (eligible) {
            budget = PlaybackWorkBudget.current(context)
            delay(1000L)
        }
    }
    val observe = LyraGlowPolicy.mayObserve(eligible, visible && onScreen, appearance.economy, appearance.motion, scale,
        severe = LyraGlowPolicy.severeBudget(budget?.studioSearches))
    val frame = if (observe) LyraSpeechMeter.frame.collectAsState() else null
    val measured = LyraGlowPolicy.level(frame?.value?.level)
    val target = LyraGlowPolicy.glowAlpha(measured)
    // Only measured voice may brighten the flash. Unknown or silent PCM
    // immediately clears it; no phase oscillator or ongoing polling.
    val intensity by androidx.compose.animation.core.animateFloatAsState(
        targetValue = target,
        animationSpec = if (observe && budget?.extraPrefetch == true && measured != null && target > 0f)
            tween(70, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
        label = "Lyra voice flash",
    )
    val glow = remember {
        Brush.radialGradient(listOf(
            Color(0xFFF1FFD3),
            Color(0xFFB7F322).copy(alpha = .85f),
            Color(0xFF66C337).copy(alpha = .42f),
            Color.Transparent,
        ))
    }
    val nucleus = remember {
        Brush.radialGradient(listOf(Color(0xFFE8FFB5), Color(0xFF87CB52), Color(0xFF265C37)))
    }
    val speechTint = remember {
        val colors = LyraPalette.colors(LyraVisualState.Speaking)
        Brush.linearGradient(listOf(colors.first, colors.second))
    }
    Canvas(modifier.onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        onScreen = bounds.width > 0f && bounds.height > 0f
    }) {
        val min = size.minDimension
        if (min <= 0f) return@Canvas
        val mid = Offset(size.width * .5f, size.height * .5f)
        val alpha = if (observe) intensity else 0f
        if (alpha > 0f) drawCircle(glow, radius = min * .49f, center = mid, alpha = alpha)
        drawCrystalNucleus(mid, min, nucleus, LyraPalette.lime, alpha)
        // Keep the existing pulse core beneath the restored bar silhouette.
        drawCircle(LyraPalette.lime.copy(alpha = .28f + alpha * .72f),
            radius = min * .12f, center = mid)
        // Preserve the seven-bar signature at rest; only measured voice expands it.
        // One meter drives both layers; there is no synthetic waveform or second clock.
        val envelope = if (observe) LyraGlowPolicy.speechEnvelope(measured) else 0f
        drawLyraBars(mid, min, speechTint, LyraVisualState.Speaking, envelope,
            preparing = false, phase = 0f, animated = false)
        // If decoded PCM is unavailable, real clip progress can advance a
        // small, subdued status line. It is never used as an amplitude.
        val progress = if (observe) LyraGlowPolicy.fallbackProgress(measured, frame?.value?.progress) else null
        if (progress != null) {
            val start = Offset(mid.x - min * .22f, mid.y + min * .29f)
            val end = Offset(mid.x + min * .22f, start.y)
            val width = (min * .025f).coerceAtLeast(.8f)
            drawLine(LyraPalette.lime.copy(alpha = .16f), start, end, strokeWidth = width, cap = StrokeCap.Round)
            if (progress > 0f) drawLine(LyraPalette.lime.copy(alpha = .62f), start,
                Offset(start.x + (end.x - start.x) * progress, start.y), strokeWidth = width, cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun LyraEmblem(
    state: LyraVisualState,
    modifier: Modifier = Modifier,
    microphoneLevel: Float? = null,
    preparing: Boolean = false,
    visible: Boolean = true,
) {
    // Speaking has its own measured envelope and crystal pulse, without a decorative clock.
    if (state == LyraVisualState.Speaking) {
        LyraSpeakingGlow(modifier, visible)
        return
    }
    val context = LocalContext.current
    val motion = AppMotion.durationScale.scaleFactor
    val appearance = LocalQoreAppearance.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    var onScreen by remember { mutableStateOf(false) }
    val actuallyVisible = visible && onScreen
    val canAnimate = LyraMotionPolicy.mayAnimate(state, foreground, actuallyVisible, appearance.economy, motion, appearance.motion)
    // Economy keeps a low-cost real signal indicator while suppressing the decorative clock.
    val meterVisible = foreground && actuallyVisible && appearance.motion && motion.isFinite() && motion > 0f
    val decorate = canAnimate
    var phase by remember { mutableFloatStateOf(0f) }
    var fullBudget by remember { mutableStateOf(false) }
    var severe by remember { mutableStateOf(false) }
    LaunchedEffect(decorate, state, preparing, motion, appearance.immersive) {
        phase = 0f
        fullBudget = false
        severe = false
        if (!decorate) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        val period = LyraMotionPolicy.periodMs(state, preparing, motion)
        var refreshAt = start
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (now >= refreshAt) {
                val budget = PlaybackWorkBudget.current(context)
                fullBudget = budget.extraPrefetch
                severe = budget.studioSearches == 0
                refreshAt = now + 1000L
            }
            if (severe) {
                phase = 0f
                delay(1000L)
            } else {
                // Decorative highlight runs on display frames; the balanced / thermal profile
                // waits between frames rather than continuously waking the rendering pipeline.
                val interval = LyraMotionPolicy.frameIntervalMs(appearance.immersive, fullBudget, severe)
                // Throttle even on 120 Hz screens; align actual drawing to the next display frame.
                delay((interval - 4L).coerceAtLeast(1L))
                withFrameNanos {
                    val elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)
                    phase = (elapsed % period).toFloat() / period
                }
            }
        }
    }
    // Confirmations, completions and failures use one finite fade, never a repeating animation.
    val terminalReveal = remember(state) { Animatable(1f) }
    LaunchedEffect(state, actuallyVisible, foreground, appearance.economy, appearance.motion, motion) {
        if (state.terminal && actuallyVisible && foreground && !appearance.economy &&
            appearance.motion && motion.isFinite() && motion > 0f && PlaybackWorkBudget.current(context).extraPrefetch) {
            terminalReveal.snapTo(.35f)
            terminalReveal.animateTo(1f, tween(160))
        } else terminalReveal.snapTo(1f)
    }
    val activeMotion = decorate && !severe
    // Real voice/mic levels come from the existing processors; unavailable signal remains null.
    val reactive = if (!meterVisible || severe) null else when (state) {
        LyraVisualState.Listening -> microphoneLevel
        else -> null
    }
    // Reset the interpolation when entering a different voice state so an old mic sample cannot
    // appear as outgoing speech. Read animation values inside the DrawScope only.
    val envelope = key(state) {
        androidx.compose.animation.core.animateFloatAsState(
            targetValue = LyraBarPolicy.measuredLevel(reactive),
            animationSpec = if (canAnimate && !severe && fullBudget)
                tween(90, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
            label = "Lyra measured envelope",
        )
    }
    val colors = LyraPalette.colors(state)
    val tint = remember(colors) { Brush.linearGradient(listOf(colors.first, colors.second)) }
    val nucleus = remember(colors) { Brush.radialGradient(listOf(Color.White, colors.first, colors.second.copy(alpha = .38f))) }
    Canvas(modifier.onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        onScreen = bounds.width > 0f && bounds.height > 0f
    }) {
        val min = size.minDimension
        if (min <= 0f) return@Canvas
        val mid = Offset(size.width * .5f, size.height * .5f)
        val currentPhase = if (activeMotion) phase else 0f
        // Decay the last genuine sample briefly when it expires; no phase-driven height.
        val level = if (meterVisible && !severe) envelope.value else 0f
        drawCrystalNucleus(mid, min, nucleus, colors.first, if (state == LyraVisualState.Listening) level else 0f)
        // Orbit is only the existing listening/thinking application status.
        if (LyraMotionPolicy.active(state)) {
            val diameter = min * .89f
            val origin = Offset(mid.x - diameter / 2f, mid.y - diameter / 2f)
            val bounds = Size(diameter, diameter)
            val ring = Stroke(width = (min * .023f).coerceAtLeast(.85f), cap = StrokeCap.Round)
            drawCircle(colors.first.copy(alpha = .18f), radius = diameter / 2f, center = mid, style = ring)
            val angle = -90f + 360f * currentPhase
            val sweep = when (state) {
                LyraVisualState.Thinking -> if (preparing) 96f else 66f
                LyraVisualState.Searching -> 126f
                LyraVisualState.Generating -> 180f
                LyraVisualState.Listening -> 74f
                else -> 108f
            }
            drawArc(colors.first.copy(alpha = .90f), angle, sweep, false,
                topLeft = origin, size = bounds, style = ring)
            drawArc(colors.second.copy(alpha = .76f), angle + 180f, 34f, false,
                topLeft = origin, size = bounds, style = ring)
        } else if (state == LyraVisualState.Ready || state.terminal) {
            drawCircle(colors.first.copy(alpha = .5f), radius = min * .445f, center = mid,
                style = Stroke(width = (min * .023f).coerceAtLeast(.85f)))
        }
        if (state.terminal) {
            val w = (min * .055f).coerceAtLeast(1f)
            val emblemColor = colors.first.copy(alpha = terminalReveal.value)
            if (state == LyraVisualState.Error) {
                drawLine(emblemColor, mid + Offset(-min * .13f, -min * .13f),
                    mid + Offset(min * .13f, min * .13f), strokeWidth = w, cap = StrokeCap.Round)
                drawLine(emblemColor, mid + Offset(-min * .13f, min * .13f),
                    mid + Offset(min * .13f, -min * .13f), strokeWidth = w, cap = StrokeCap.Round)
            } else {
                val turn = mid + Offset(-min * .04f, min * .095f)
                drawLine(emblemColor, mid + Offset(-min * .16f, -min * .025f), turn, strokeWidth = w, cap = StrokeCap.Round)
                drawLine(emblemColor, turn, mid + Offset(min * .17f, -min * .12f), strokeWidth = w, cap = StrokeCap.Round)
            }
            return@Canvas
        }
        drawLyraBars(mid, min, tint, state, level, preparing, currentPhase, activeMotion)
    }
}

/** Shared original bar proportions, used by speech and every other Lyra state. */
private fun DrawScope.drawLyraBars(mid: Offset, min: Float, tint: Brush, state: LyraVisualState,
                                   level: Float, preparing: Boolean, phase: Float, animated: Boolean) {
    val barWidth = min * .073f
    val stride = min * .103f
    val centerIndex = (LyraBarPolicy.count - 1) / 2f
    for (i in 0 until LyraBarPolicy.count) {
        val height = min * LyraBarPolicy.height(state, i, level, preparing)
        val x = mid.x + (i - centerIndex) * stride - barWidth * .5f
        val y = mid.y - height * .5f
        val alpha = LyraBarPolicy.opacity(state, i, phase, animated, preparing)
        drawRoundRect(tint, topLeft = Offset(x, y), size = Size(barWidth, height),
            cornerRadius = CornerRadius(barWidth * .5f, barWidth * .5f), alpha = alpha)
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
    val availability = if (es) { if (enabled) "Locutor activo" else "Locutor silenciado" }
        else { if (enabled) "DJ enabled" else "DJ muted" }
    val activity = when (state) {
        LyraVisualState.Listening -> if (es) "Escuchando" else "Listening"
        LyraVisualState.Thinking -> if (preparing) { if (es) "Preparando sesión" else "Preparing session" }
            else { if (es) "Buscando música" else "Finding music" }
        LyraVisualState.Searching -> if (es) "Buscando música" else "Finding music"
        LyraVisualState.Generating -> if (es) "Generando voz" else "Generating voice"
        LyraVisualState.Confirmed -> if (es) "Petición recibida" else "Request received"
        LyraVisualState.Finished -> if (es) "Finalizado" else "Finished"
        LyraVisualState.Error -> if (es) "No se pudo completar" else "Could not complete"
        LyraVisualState.Speaking -> if (es) "Anunciando" else "Announcing"
        LyraVisualState.Ready -> if (es) "Sesión lista" else "Session ready"
        else -> null
    }
    val label = listOfNotNull("Lyra", availability, activity).joinToString(". ")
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
    val holdGlass = qoreAreaGlassEnabled(QoreGlassArea.Player, respectGlobal = false)
    val baseFill = if (enabled) Color(0xFF16382B).copy(alpha = opacity) else LyraPalette.ink.copy(alpha = opacity)
    Box(
        modifier
            .then(
                if (holdGlass) {
                    Modifier.qoreGlassSurface(
                        shape = CircleShape,
                        fallback = baseFill,
                        respectGlobal = false,
                        area = QoreGlassArea.Player,
                        cornerRadiusDp = -1f,
                    )
                } else {
                    Modifier
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                if (enabled) listOf(Color(0xFF16382B).copy(alpha = opacity), Color(0xFF314429).copy(alpha = opacity))
                                else listOf(Color(0xFF29332F).copy(alpha = opacity), LyraPalette.ink.copy(alpha = opacity))
                            )
                        )
                        .border(1.dp, LyraPalette.rim, CircleShape)
                }
            )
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

