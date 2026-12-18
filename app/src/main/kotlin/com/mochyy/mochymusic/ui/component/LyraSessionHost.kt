package com.mochyy.mochymusic.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mochyy.mochymusic.playback.MusicService
import com.mochyy.mochymusic.playback.dj.LyraSessionStage
import com.mochyy.mochymusic.ui.utils.AppMotion
import kotlinx.coroutines.delay

/** One window for both entry points. Dismissing it never changes playback. */
@Composable
internal fun LyraSessionHost(service: MusicService) {
    var hiddenId by rememberSaveable { mutableStateOf<Long?>(null) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) return
    val session by service.lyraSession.collectAsState()
    val frame = session ?: return
    if (frame.id == hiddenId) return

    val config = LocalConfiguration.current
    val es = config.locales[0].language == "es"
    fun label(spanish: String, english: String) = if (es) spanish else english
    val status = when (frame.stage) {
        LyraSessionStage.SELECTING -> label("Seleccionando canciones…", "Selecting songs…")
        LyraSessionStage.CONTEXT -> label("Consultando información musical…", "Gathering music context…")
        LyraSessionStage.VOICE -> label("Generando la voz…", "Generating the voice…")
        LyraSessionStage.READY -> label("Tu sesión está lista", "Your session is ready")
        LyraSessionStage.SPEAKING -> label("Lyra presenta", "Lyra introduces")
    }
    val motion = AppMotion.durationScale.scaleFactor
    val visual = when {
        motion == 0f -> LyraVisualState.Idle
        frame.stage == LyraSessionStage.SPEAKING -> LyraVisualState.Speaking
        frame.stage == LyraSessionStage.READY -> LyraVisualState.Idle
        else -> LyraVisualState.Thinking
    }
    val hide = { hiddenId = frame.id }
    val shape = RoundedCornerShape(28.dp)
    val sheen = remember {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = .09f), Color.Transparent, Color.Black.copy(alpha = .18f)))
    }
    key(frame.id) {
        Dialog(onDismissRequest = hide, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(
                modifier = Modifier.padding(16.dp).widthIn(max = 408.dp).fillMaxWidth()
                    .clip(shape).background(LyraPalette.panel).background(sheen)
                    .border(1.dp, LyraPalette.rim, shape)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SessionEmblem(frame.stage, visual, motion, Modifier.size(if (config.screenHeightDp < 420) 48.dp else 76.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Lyra", color = Color.White, style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() })
                        Text(status, color = LyraPalette.pale, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (stage in LyraSessionStage.values()) {
                        val tint = if (stage.ordinal <= frame.stage.ordinal) LyraPalette.lime else Color.White.copy(alpha = .22f)
                        Box(Modifier.weight(1f).height(3.dp).background(tint, CircleShape))
                    }
                }
                if (frame.title.isNotBlank() || frame.artist.isNotBlank()) {
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (frame.title.isNotBlank()) Text(frame.title, color = Color.White, textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (frame.artist.isNotBlank()) Text(frame.artist, color = LyraPalette.lime, textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (frame.script.isNotBlank()) {
                    SessionScript(frame.script, if (frame.stage == LyraSessionStage.SPEAKING) 0f else motion)
                    if (frame.source.isNotBlank()) {
                        Text(label("Fuente · ", "Source · ") + frame.source, style = MaterialTheme.typography.labelMedium,
                            color = LyraPalette.pale, textAlign = TextAlign.Center)
                    }
                }
                if (frame.stage != LyraSessionStage.SELECTING) {
                    Button(onClick = { service.skipLyraSession(frame.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LyraPalette.lime, contentColor = LyraPalette.ink)) {
                        Text(label("Omitir introducción", "Skip introduction"), textAlign = TextAlign.Center)
                    }
                }
                TextButton(onClick = hide, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(label("Ocultar", "Hide"), color = Color.White)
                }
            }
        }
    }
}

/** One lightweight, stage-driven ring. No guessed percentage and no delay of real audio. */
@Composable
private fun SessionEmblem(stage: LyraSessionStage, visual: LyraVisualState, motion: Float, modifier: Modifier) {
    val context = LocalContext.current
    val turn = remember { Animatable(0f) }
    LaunchedEffect(stage, motion) {
        turn.snapTo(0f)
        if (stage != LyraSessionStage.READY && motion > 0f && PlaybackWorkBudget.current(context).extraPrefetch) {
            val period = when (stage) {
                LyraSessionStage.SELECTING -> 1500
                LyraSessionStage.CONTEXT -> 2100
                LyraSessionStage.VOICE -> 1000
                else -> 700
            }
            while (PlaybackWorkBudget.current(context).extraPrefetch) {
                turn.animateTo(360f, tween(period))
                turn.snapTo(0f)
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        LyraEmblem(visual, Modifier.fillMaxSize(.84f))
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(LyraPalette.lime.copy(alpha = .15f), radius = size.minDimension / 2f - 2.dp.toPx(),
                style = Stroke(2.dp.toPx()))
            val sweep = when (stage) {
                LyraSessionStage.SELECTING -> 78f
                LyraSessionStage.CONTEXT -> 145f
                LyraSessionStage.VOICE -> 220f
                LyraSessionStage.READY -> 360f
                LyraSessionStage.SPEAKING -> 300f
            }
            val inset = 2.dp.toPx()
            drawArc(LyraPalette.lime, startAngle = -90f + turn.value, sweepAngle = sweep, useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

/** Reserve the final line breaks and expose one complete utterance to screen readers. */
@Composable
private fun SessionScript(script: String, motion: Float) {
    var end by remember(script) { mutableIntStateOf(0) }
    LaunchedEffect(script, motion) {
        if (motion <= 0f) {
            end = script.length
            return@LaunchedEffect
        }
        val words = Regex("\\S+").findAll(script).toList()
        val interval = (85 * motion).toLong().coerceIn(1L, (1800L / words.size.coerceAtLeast(1)).coerceAtLeast(1L))
        for (word in words) {
            if (word.range.last < end) continue
            end = word.range.last + 1
            delay(interval)
        }
        end = script.length
    }
    Text(
        text = buildAnnotatedString {
            append(script)
            if (end < script.length) addStyle(SpanStyle(color = Color.Transparent), end, script.length)
        },
        modifier = Modifier.fillMaxWidth().background(LyraPalette.ink.copy(alpha = .55f), RoundedCornerShape(16.dp))
            .padding(16.dp).clearAndSetSemantics { contentDescription = script },
        color = Color.White, style = MaterialTheme.typography.bodyLarge,
    )
}
