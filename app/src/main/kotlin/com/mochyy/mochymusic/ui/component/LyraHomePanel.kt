package com.mochyy.mochymusic.ui.component

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.extensions.isManualQueued
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mochyy.mochymusic.models.QueueData
import com.mochyy.mochymusic.playback.voice.LyraRefinementPolicy
import com.mochyy.mochymusic.playback.dj.DjVoice
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import com.mochyy.mochymusic.R
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.constants.HideExplicitKey
import com.mochyy.mochymusic.constants.HideVideoSongsKey
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.playback.voice.LyraCommands
import com.mochyy.mochymusic.playback.voice.LyraHomePicks
import com.mochyy.mochymusic.playback.voice.LyraRequest
import com.mochyy.mochymusic.playback.voice.VoicePicker
import com.mochyy.mochymusic.utils.NotRecommended
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun LyraHomePanel(
    database: MusicDatabase,
    player: PlayerConnection,
    familiar: List<MediaMetadata>,
    recommendations: List<MediaMetadata>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val es = context.resources.configuration.locales[0].language == "es"
    fun localized(spanish: String, english: String) = if (es) spanish else english
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    val prefs = remember(context) { DjVoice.prefs(context) }
    var fmEnabled by remember(prefs) { mutableStateOf(prefs.getBoolean("enabled", false)) }
    val speaking by player.service.lyraSpeaking.collectAsState()
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "enabled") fmEnabled = prefs.getBoolean("enabled", false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun submit(raw: String) {
        if (busy) return
        val refinement = LyraRefinementPolicy.parse(raw)
        val request = if (refinement != null) LyraRequest.Native(raw, LyraRequest.Kind.Mood) else LyraCommands.parse(raw) ?: return
        val previousContext = player.service.lyraQueueContext()
        val currentItems = if (compact || refinement != null) player.queueWindows.value.take(100).filterNot { refinement != null && it.mediaItem.isManualQueued }.mapNotNull { it.mediaItem.metadata } else emptyList()
        val available = (familiar + recommendations + currentItems).distinctBy { it.id }
        if (refinement != null && previousContext == null) {
            message = localized("Primero pide un artista o género", "First request an artist or genre")
            return
        }
        busy = true
        message = ""
        scope.launch {
            try {
                val queue = if (refinement != null && previousContext != null) {
                    val selected = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val cache = com.mochyy.mochymusic.catalog.AdaptiveGenreCache(context.applicationContext)
                        currentItems.filter { LyraRefinementPolicy.matches(refinement, cache.genreTags(it)) }
                    }
                    val picks = LyraHomePicks.select(selected.shuffled(), player.mediaMetadata.value?.id,
                        context.dataStore.get(HideExplicitKey, false), context.dataStore.get(HideVideoSongsKey, false), NotRecommended::blocks)
                    if (picks.isEmpty()) null else ListQueue(title = previousContext.query ?: "Lyra", items = picks.map(MediaMetadata::toMediaItem),
                        restrictAutoplay = true, lyraContext = previousContext.copy(refinement = refinement))
                } else when (request) {
                    LyraRequest.Resume -> {
                        player.play()
                        null
                    }
                    LyraRequest.Surprise, LyraRequest.Discover -> {
                        val candidates = if (request == LyraRequest.Surprise) (if (compact) currentItems else familiar).shuffled() + recommendations.shuffled()
                            else recommendations.filterNot { song -> familiar.any { it.id == song.id } }.shuffled() + recommendations.shuffled()
                        val picks = LyraHomePicks.select(
                            candidates, player.mediaMetadata.value?.id,
                            context.dataStore.get(HideExplicitKey, false),
                            context.dataStore.get(HideVideoSongsKey, false),
                            NotRecommended::blocks,
                        )
                        picks.takeIf { it.isNotEmpty() }?.let {
                            ListQueue(title = "Lyra", items = it.map(MediaMetadata::toMediaItem))
                        }
                    }
                    is LyraRequest.Native -> withTimeoutOrNull(15_000L) {
                        val cached = if (request.kind == LyraRequest.Kind.Genre) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val cache = com.mochyy.mochymusic.catalog.AdaptiveGenreCache(context.applicationContext)
                            available.filter {
                                com.mochyy.mochymusic.playback.voice.LyraContextPolicy.matchesGenre(request.query, cache.genreTags(it))
                            }
                        } else emptyList()
                        val picks = LyraHomePicks.select(cached.shuffled(), player.mediaMetadata.value?.id,
                            context.dataStore.get(HideExplicitKey, false), context.dataStore.get(HideVideoSongsKey, false), NotRecommended::blocks)
                        if (picks.isNotEmpty()) ListQueue(title = request.query, items = picks.map(MediaMetadata::toMediaItem), restrictAutoplay = true)
                        else VoicePicker(context.applicationContext, database).queueForLyra(request, available)
                    }
                }
                if (queue != null) {
                    val resolved = if (queue is ListQueue && queue.restrictAutoplay && queue.lyraContext == null && request is LyraRequest.Native)
                        ListQueue(queue.title, queue.items, queue.startIndex, queue.position, queue.playlistId, queue.disableShuffle,
                            restrictAutoplay = true, lyraContext = QueueData.LyraData(request.query, request.kind.name, request.exclusive))
                    else queue
                    com.mochyy.mochymusic.playback.dj.LyraSpeechRequests.register(resolved, LyraCommands.speechKind(request))
                    player.playQueue(resolved)
                }
                message = if (queue != null || request == LyraRequest.Resume)
                    localized("Petición recibida", "Request received")
                else if (refinement != null) localized("No encontré coincidencias verificadas; conservo tu música", "No verified matches; keeping your music")
                else localized("No encontré canciones disponibles", "No available songs found")
                if (queue != null || request == LyraRequest.Resume) open = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = localized("No pude completar la petición", "Could not complete the request")
            } finally {
                busy = false
            }
        }
    }
    val latestSubmit by rememberUpdatedState<(String) -> Unit> { heard -> query = heard; submit(heard) }
    fun stopVoice() {
        val old = recognizer
        recognizer = null
        listening = false
        old?.let { runCatching { it.cancel(); it.destroy() } }
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        listening = false
        if (open && result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(latestSubmit)
        }
    }
    fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, context.resources.configuration.locales[0].toLanguageTag())
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    fun startVoice() {
        if (busy || listening || !open) return
        message = ""
        val offline = com.mochyy.mochymusic.utils.OfflineMode.isOn
        val engine = runCatching {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else if (!offline && SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context)
            else null
        }.getOrNull()
        if (engine == null) {
            if (offline) { message = localized("Reconocimiento local no disponible", "On-device recognition unavailable"); return }
            try { listening = true; voiceLauncher.launch(speechIntent()) }
            catch (_: Exception) { listening = false; message = localized("Reconocimiento de voz no disponible", "Speech recognition unavailable") }
            return
        }
        recognizer = engine
        listening = true
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                if (recognizer !== engine) return
                stopVoice()
                message = localized("No pude reconocer la voz. Intenta de nuevo o escribe.", "Voice recognition failed. Try again or type.")
            }
            override fun onResults(results: Bundle?) {
                if (recognizer !== engine) return
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                stopVoice()
                if (open && !heard.isNullOrBlank()) latestSubmit(heard)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        try { engine.startListening(speechIntent().putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)) }
        catch (_: Exception) { stopVoice(); message = localized("Reconocimiento no disponible", "Recognition unavailable") }
    }
    val latestStartVoice by rememberUpdatedState<() -> Unit> { startVoice() }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && open) latestStartVoice()
        else if (!allowed) message = localized("Permite el micrófono o escribe tu petición", "Allow microphone or type your request")
    }
    fun requestVoice() {
        if (busy) return
        if (listening) { recognizer?.stopListening(); return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoice()
        else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && recognizer != null) stopVoice()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stopVoice() }
    }
    LaunchedEffect(open) { if (!open) stopVoice() }
    val state = when {
        listening -> LyraVisualState.Listening
        busy -> LyraVisualState.Thinking
        speaking && fmEnabled -> LyraVisualState.Speaking
        !fmEnabled && compact -> LyraVisualState.Silent
        else -> LyraVisualState.Idle
    }
    fun toggleFm() { player.service.setLyraAnnouncements(!fmEnabled) }
    if (compact) {
        LyraHoldButton(state, fmEnabled, { query = ""; message = ""; open = true }, { toggleFm() }, modifier)
    } else {
        val shape = RoundedCornerShape(22.dp)
        Card(modifier = modifier.fillMaxWidth(), shape = shape, colors = CardDefaults.cardColors(containerColor = Color.Transparent)) {
            Column(Modifier.fillMaxWidth().clip(shape).background(LyraPalette.panel)
                .border(1.dp, LyraPalette.rim, shape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LyraEmblem(state, Modifier.size(58.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Lyra", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                        Text(localized("Tu asistente musical", "Your music assistant"), color = LyraPalette.pale, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = LyraPalette.lime, contentColor = LyraPalette.ink),
                        onClick = { submit("sorpréndeme") }) { Text(localized("Sorpréndeme", "Surprise me"), maxLines = 1) }
                    Button(enabled = !busy, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = LyraPalette.ink, contentColor = LyraPalette.pale),
                        onClick = { query = ""; message = ""; open = true }) { Text(localized("Pedir música", "Request music"), maxLines = 1) }
                }
                if (message.isNotBlank() || busy) Text(if (busy) localized("Buscando…", "Searching…") else message,
                    color = LyraPalette.pale, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!busy) { stopVoice(); open = false } },
        containerColor = LyraPalette.ink,
        titleContentColor = Color.White,
        textContentColor = LyraPalette.pale,
        shape = RoundedCornerShape(26.dp),
        title = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                LyraEmblem(state, Modifier.size(76.dp))
                Text("Lyra", style = MaterialTheme.typography.headlineSmall)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(localized("¿Qué quieres escuchar?", "What do you want to hear?"))
                OutlinedTextField(value = query, onValueChange = { query = it.take(200) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(localized("Canción, artista o género", "Song, artist or genre")) }, singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = LyraPalette.lime, unfocusedBorderColor = LyraPalette.pale.copy(alpha = .5f),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = LyraPalette.lime, contentColor = LyraPalette.ink),
                    onClick = { requestVoice() }) {
                    Text(if (listening) localized("Terminar", "Finish") else localized("Hablar", "Speak"))
                }
                if (listening || busy || message.isNotBlank()) Text(when {
                    listening -> localized("Escuchando…", "Listening…")
                    busy -> localized("Buscando tu música…", "Finding your music…")
                    else -> message
                }, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !busy && !listening && query.isNotBlank(), onClick = { submit(query) }) {
            Text(localized("Reproducir", "Play"), color = LyraPalette.lime)
        } },
        dismissButton = { TextButton(enabled = !busy, onClick = { stopVoice(); open = false }) { Text(localized("Cerrar", "Close"), color = LyraPalette.pale) } },
    )
}
