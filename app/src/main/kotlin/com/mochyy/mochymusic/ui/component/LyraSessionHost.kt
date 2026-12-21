package com.mochyy.mochymusic.ui.component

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
import androidx.lifecycle.repeatOnLifecycle
import com.mochyy.mochymusic.playback.MusicService
import com.mochyy.mochymusic.playback.dj.DjVoice
import com.mochyy.mochymusic.playback.dj.LyraPresentationMode
import com.mochyy.mochymusic.playback.dj.LyraSessionStage
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.playback.dj.LyraSpeechMeter
import com.mochyy.mochymusic.ui.utils.AppMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

/** One window for both entry points. Dismissing it never changes playback. */
@Composable
internal fun LyraSessionHost(service: MusicService, onOpenPlayer: (String) -> Unit) {
    var hiddenId by rememberSaveable { mutableStateOf<Long?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycle by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val openPlayer by rememberUpdatedState(onOpenPlayer)
    LaunchedEffect(service, lifecycleOwner) {
        // A hidden session, background completion or previous command must not reopen the player.
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            service.lyraSessionCompleted.collect { completion ->
                val mode = LyraPresentationMode.from(DjVoice.prefs(service).getString(LyraPresentationMode.Preference, null))
                if (mode.opensPlayer && completion.id != hiddenId && service.lyraSession.value == null)
                    openPlayer(completion.mediaId)
            }
        }
    }
    if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) return
    val session by service.lyraSession.collectAsState()
    val frame = session ?: return
    if (frame.id == hiddenId) return
    val speaking by LyraSpeechMeter.active.collectAsState()
    val mode = remember(frame.id) {
        LyraPresentationMode.from(DjVoice.prefs(service).getString(LyraPresentationMode.Preference, null))
    }
    val cinematic = mode == LyraPresentationMode.CINEMATIC && frame.stage == LyraSessionStage.SPEAKING

    val config = LocalConfiguration.current
    val es = config.locales[0].language == "es"
    fun label(spanish: String, english: String) = if (es) spanish else english
    val status = when (frame.stage) {
        LyraSessionStage.SELECTING -> label("Seleccionando canciones…", "Selecting songs…")
        LyraSessionStage.CONTEXT -> label("Consultando información musical…", "Gathering music context…")
        LyraSessionStage.VOICE -> label("Generando la voz…", "Generating the voice…")
        LyraSessionStage.READY -> label("Tu sesión está lista", "Your session is ready")
        LyraSessionStage.SPEAKING -> if (speaking) label("Lyra presenta", "Lyra introduces")
            else label("Finalizando…", "Finishing…")
    }
    val motion = if (com.mochyy.mochymusic.ui.theme.qoreMotionActive(respectGlobal = false)) AppMotion.durationScale.scaleFactor else 0f
    val visual = when {
        frame.stage == LyraSessionStage.SPEAKING -> if (speaking) LyraVisualState.Speaking else LyraVisualState.Ready
        frame.stage == LyraSessionStage.READY -> LyraVisualState.Ready
        else -> LyraVisualState.Thinking
    }
    val hide = { hiddenId = frame.id }
    val shape = RoundedCornerShape(28.dp)
    val sheen = remember {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = .09f), Color.Transparent, Color.Black.copy(alpha = .18f)))
    }
    key(frame.id) {
        Dialog(onDismissRequest = hide, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ApplyQoreDialogWindowBlur(QoreGlassArea.Overlays)
            val glassActive = qoreAreaGlassEnabled(QoreGlassArea.Overlays)
            Box(
                modifier = if (cinematic) Modifier.fillMaxSize().background(
                    Brush.radialGradient(listOf(LyraPalette.colors(visual).first.copy(alpha = .55f), LyraPalette.ink))
                ) else Modifier.wrapContentSize(),
                contentAlignment = Alignment.Center,
            ) {
            Column(
                modifier = Modifier.padding(16.dp).widthIn(max = 408.dp).fillMaxWidth()
                    .then(
                        if (glassActive) {
                            Modifier.qoreGlassSurface(
                                shape = shape,
                                fallback = LyraPalette.panel,
                                area = QoreGlassArea.Overlays,
                                cornerRadiusDp = 28f,
                            )
                        } else {
                            Modifier.clip(shape).background(LyraPalette.panel).background(sheen)
                                .border(1.dp, LyraPalette.rim, shape)
                        }
                    )
                    .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (cinematic) {
                    SessionEmblem(frame.stage, visual, Modifier.size(if (config.screenHeightDp < 420) 80.dp else 176.dp))
                    Text("Lyra", color = Color.White, style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() })
                    Text(status, color = LyraPalette.pale, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SessionEmblem(frame.stage, visual, Modifier.size(if (config.screenHeightDp < 420) 48.dp else 76.dp))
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
}

/** One lightweight, stage-driven ring. No guessed percentage and no delay of real audio. */
@Composable
private fun SessionEmblem(stage: LyraSessionStage, visual: LyraVisualState, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        LyraEmblem(
            visual,
            Modifier.fillMaxSize(.86f),
            preparing = stage == LyraSessionStage.CONTEXT || stage == LyraSessionStage.VOICE,
        )
        Canvas(Modifier.fillMaxSize()) {
            val inset = 2.dp.toPx()
            drawCircle(LyraPalette.lime.copy(alpha = .12f), radius = size.minDimension / 2f - inset,
                style = Stroke(1.5.dp.toPx()))
            // Each segment corresponds to an actual completed stage, never guessed progress.
            val sweep = 360f * (stage.ordinal + 1) / LyraSessionStage.values().size
            drawArc(LyraPalette.colors(visual).second, -90f, sweep, false,
                topLeft = androidx.compose.ui.geometry.Offset(inset,inset),
                size = androidx.compose.ui.geometry.Size(size.width - inset*2,size.height - inset*2),
                style = Stroke(1.5.dp.toPx(),cap = StrokeCap.Round))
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

