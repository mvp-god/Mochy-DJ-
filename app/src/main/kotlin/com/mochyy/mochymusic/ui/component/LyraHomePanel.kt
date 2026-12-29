package com.mochyy.mochymusic.ui.component

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.mochyy.mochymusic.playback.voice.LyraCommandGuide
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import com.mochyy.mochymusic.playback.voice.LyraQueueEdits
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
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
import com.mochyy.mochymusic.playback.dj.LyraSessionStage
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.playback.dj.LyraSpeechMeter
import androidx.compose.ui.Alignment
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
import kotlinx.coroutines.flow.collect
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
    compactOpacity: Float = 1f,
    onCompactDrag: ((Offset) -> Unit)? = null,
    onCompactDragEnd: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val es = context.resources.configuration.locales[0].language == "es"
    fun localized(spanish: String, english: String) = if (es) spanish else english
    var open by remember { mutableStateOf(false) }
    var guideOpen by remember { mutableStateOf(false) }
    var micLevel by remember { mutableStateOf<Float?>(null) }
    var meterAt by remember { mutableLongStateOf(0L) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var decodingVoice by remember { mutableStateOf(false) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var microphonePause by remember(player) { mutableStateOf<Boolean?>(null) }
    fun finishCapture() {
        val resume = microphonePause ?: return
        microphonePause = null
        player.service.endLyraListening(resume)
    }
    fun startPlayback(action: () -> Unit) {
        val resume = microphonePause
        microphonePause = null
        if (resume != null) player.service.handOffLyraListening(resume, action) else action()
    }
    val crystalFeedback = remember(player.service) { LyraCrystalFeedbacks.forService(player.service) }
    val crystalFrame by crystalFeedback.state.collectAsState()
    LaunchedEffect(crystalFrame) {
        val frame = crystalFrame ?: return@LaunchedEffect
        kotlinx.coroutines.delay((frame.expiresAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        crystalFeedback.expire(frame.sequence, SystemClock.elapsedRealtime())
    }
    LaunchedEffect(player.service) {
        player.service.lyraSessionCompleted.collect { completion ->
            if (completion.voiced) crystalFeedback.complete(completion.id, SystemClock.elapsedRealtime())
            else crystalFeedback.show(LyraVisualState.Confirmed, SystemClock.elapsedRealtime())
        }
    }
    fun respond(text: String, result: LyraVisualState, announce: Boolean = true) {
        message = text
        crystalFeedback.show(result, SystemClock.elapsedRealtime())
        if (announce) player.service.queueLyraReply(text)
    }
    val preRollPreparing by player.service.lyraPreparing.collectAsState()
    val prefs = remember(context) { DjVoice.prefs(context) }
    var fmEnabled by remember(prefs) { mutableStateOf(prefs.getBoolean("enabled", false)) }
    // The speech deck supplies one stable lifecycle even when the DJ is initialized later.
    val speaking by LyraSpeechMeter.active.collectAsState()
    // The session flow is stable even before the optional DJ instance is initialized.
    val session by player.service.lyraSession.collectAsState()
    val sessionStage = session?.stage
    var selectingJob by remember(player.service) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var selectingId by remember(player.service) { mutableStateOf<Long?>(null) }
    LaunchedEffect(session?.id, selectingId) {
        val id = selectingId ?: return@LaunchedEffect
        if (player.service.lyraSession.value?.id != id) selectingJob?.cancel()
    }
    val searching = busy || sessionStage == LyraSessionStage.SELECTING
    val preparing = sessionStage == LyraSessionStage.CONTEXT || sessionStage == LyraSessionStage.VOICE ||
        (sessionStage == null && preRollPreparing)
    val sessionReady = sessionStage == LyraSessionStage.READY
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "enabled") fmEnabled = prefs.getBoolean("enabled", false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun submit(raw: String) {
        if (busy) return
        val transport = LyraCommandGuide.transport(raw)
        if (transport != null) {
            val resume = microphonePause == true
            startPlayback {
                when (transport) {
                    LyraCommandGuide.Transport.Pause -> player.pause()
                    LyraCommandGuide.Transport.Next -> { player.seekToNext(); if (resume) player.play() }
                    LyraCommandGuide.Transport.Previous -> { player.skipToPreviousSong(); if (resume) player.play() }
                }
            }
            respond(localized("Petición recibida", "Request received"), LyraVisualState.Confirmed)
            open = false
            return
        }
        val edit = LyraQueueEdits.parse(raw)
        if (edit != null) {
            message = ""
            busy = true
            scope.launch {
                try {
                    if (LyraQueueEdits.apply(edit, player, context, database, familiar + recommendations)) {
                        respond(localized("Cola actualizada", "Queue updated"), LyraVisualState.Confirmed, announce = false)
                        open = false
                    } else {
                        respond(localized("No encontré coincidencias para cambiar la cola", "No matching queue changes"), LyraVisualState.Error, announce = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    respond(localized("No pude actualizar la cola", "Could not update the queue"), LyraVisualState.Error, announce = false)
                } finally {
                    finishCapture()
                    busy = false
                }
                if (message.isNotBlank()) player.service.queueLyraReply(message)
            }
            return
        }
        val refinement = LyraRefinementPolicy.parse(raw)
        val request = if (refinement != null) LyraRequest.Native(raw, LyraRequest.Kind.Mood) else LyraCommands.parse(raw) ?: run { finishCapture(); return }
        val previousContext = player.service.lyraQueueContext()
        val currentItems = if (compact || refinement != null) player.queueWindows.value.take(100).filterNot { refinement != null && it.mediaItem.isManualQueued }.mapNotNull { it.mediaItem.metadata } else emptyList()
        val available = (familiar + recommendations + currentItems).distinctBy { it.id }
        if (refinement != null && previousContext == null) {
            finishCapture()
            respond(localized("Primero pide un artista o género", "First request an artist or genre"), LyraVisualState.Error)
            return
        }
        busy = true
        message = ""
        selectingJob = scope.launch {
            val selection = if (refinement == null && request != LyraRequest.Resume)
                player.service.selectingLyraSession() else null
            selectingId = selection
            var handedOff = false
            var replyHandledByTrack = false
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
                        startPlayback { player.play() }
                        null
                    }
                    LyraRequest.Surprise -> VoicePicker(context.applicationContext, database).surpriseRadio(
                        if (compact) emptyList() else recommendations,
                        player.mediaMetadata.value?.id,
                    )
                    LyraRequest.Discover -> {
                        val candidates = if (compact && recommendations.isEmpty()) currentItems.shuffled()
                            else recommendations.filterNot { song -> familiar.any { it.id == song.id } }.shuffled() + recommendations.shuffled()
                        val picks = LyraHomePicks.select(
                            candidates,
                            player.mediaMetadata.value?.id,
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
                if (selection != null && player.service.lyraSession.value?.id != selection) return@launch
                if (queue != null) {
                    val resolved = if (queue is ListQueue && queue.restrictAutoplay && queue.lyraContext == null && request is LyraRequest.Native)
                        ListQueue(queue.title, queue.items, queue.startIndex, queue.position, queue.playlistId, queue.disableShuffle,
                            restrictAutoplay = true, lyraContext = QueueData.LyraData(request.query, request.kind.name, request.exclusive))
                    else queue
                    if (refinement == null) com.mochyy.mochymusic.playback.dj.LyraSpeechRequests.register(resolved, LyraCommands.speechKind(request), selection)
                    selectingId = null
                    startPlayback { player.playQueue(resolved) }
                    handedOff = true
                }
                val succeeded = queue != null || request == LyraRequest.Resume
                val reply = if (succeeded) localized("Petición recibida", "Request received")
                else if (refinement != null) localized("No encontré coincidencias verificadas; conservo tu música", "No verified matches; keeping your music")
                else localized("No encontré canciones disponibles", "No available songs found")
                respond(reply, if (succeeded) LyraVisualState.Confirmed else LyraVisualState.Error, announce = false)
                // The ordinary track selection already registers its own song-linked voice request.
                // For all other outcomes, enqueue only after capture/session selection has finished.
                if (queue != null && refinement == null) replyHandledByTrack = true
                if (queue != null || request == LyraRequest.Resume) open = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                respond(localized("No pude completar la petición", "Could not complete the request"), LyraVisualState.Error, announce = false)
            } finally {
                selectingId = null
                if (!handedOff) selection?.let { player.service.finishLyraSelection(it) }
                finishCapture()
                busy = false
            }
            if (!replyHandledByTrack && message.isNotBlank()) player.service.queueLyraReply(message)
        }
    }
    val latestSubmit by rememberUpdatedState<(String) -> Unit> { heard -> query = heard; submit(heard) }
    fun stopVoice(release: Boolean = true) {
        val old = recognizer
        recognizer = null
        listening = false
        decodingVoice = false
        micLevel = null
        meterAt = 0L
        old?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        if (release) finishCapture()
    }
    fun acceptVoice(heard: String?) {
        val accepted = open && !busy && !heard.isNullOrBlank()
        stopVoice(release = !accepted)
        if (accepted) latestSubmit(heard.orEmpty())
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (listening && recognizer == null) {
            val best = if (result.resultCode == Activity.RESULT_OK) {
                com.mochyy.mochymusic.playback.voice.LyraCommands.chooseBestHypothesis(
                    result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS),
                    result.data?.getFloatArrayExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES),
                )
            } else null
            acceptVoice(best)
        }
    }
    fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, context.resources.configuration.locales[0].toLanguageTag())
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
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
            if (offline) { respond(localized("Reconocimiento local no disponible", "On-device recognition unavailable"), LyraVisualState.Error, announce = false); return }
            microphonePause = player.service.beginLyraListening()
            try { listening = true; voiceLauncher.launch(speechIntent()) }
            catch (_: Exception) { stopVoice(); respond(localized("Reconocimiento de voz no disponible", "Speech recognition unavailable"), LyraVisualState.Error, announce = false) }
            return
        }
        microphonePause = player.service.beginLyraListening()
        recognizer = engine
        listening = true
        decodingVoice = false
        try {
            engine.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { if (recognizer === engine) micLevel = null }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    if (recognizer !== engine || !listening || decodingVoice) return
                    val now = SystemClock.elapsedRealtime()
                    if (now - meterAt >= 45L) { meterAt = now; micLevel = LyraWavePolicy.microphone(rmsdB) }
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (recognizer === engine) {
                        micLevel = null
                        meterAt = 0L
                        decodingVoice = true
                    }
                }
                override fun onError(error: Int) {
                    if (recognizer !== engine) return
                    stopVoice()
                    respond(localized("No pude reconocer la voz. Intenta de nuevo o escribe.", "Voice recognition failed. Try again or type."), LyraVisualState.Error, announce = false)
                }
                override fun onResults(results: Bundle?) {
                    if (recognizer !== engine) return
                    val heard = com.mochyy.mochymusic.playback.voice.LyraCommands.chooseBestHypothesis(
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION),
                        results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES),
                    )
                    acceptVoice(heard)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (recognizer === engine && listening)
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { query = it.take(200) }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            engine.startListening(speechIntent().putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline))
        }
        catch (_: Exception) { stopVoice(); respond(localized("Reconocimiento no disponible", "Recognition unavailable"), LyraVisualState.Error, announce = false) }
    }
    val latestStartVoice by rememberUpdatedState<() -> Unit> { startVoice() }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && open) latestStartVoice()
        else if (!allowed) respond(localized("Permite el micrófono o escribe tu petición", "Allow microphone or type your request"), LyraVisualState.Error, announce = false)
    }
    fun requestVoice() {
        if (busy) return
        if (listening) {
            if (!decodingVoice && recognizer != null) {
                decodingVoice = true
                micLevel = null
                meterAt = 0L
                try { recognizer?.stopListening() } catch (_: Exception) { stopVoice() }
            }
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoice()
        else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(recognizer) {
        val current = recognizer ?: return@LaunchedEffect
        kotlinx.coroutines.delay(25_000L)
        if (recognizer === current) {
            stopVoice()
            respond(localized("Se agotó el tiempo de escucha", "Listening timed out"), LyraVisualState.Error, announce = false)
        }
    }
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && recognizer != null) stopVoice()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stopVoice() }
    }
    LaunchedEffect(open) { if (!open) stopVoice() }
    // Meter callbacks may stop without immediately delivering recognition results. Expire the
    // last measurement rather than make an old nonzero RMS look like continuing speech.
    LaunchedEffect(listening, decodingVoice) {
        while (listening && !decodingVoice) {
            kotlinx.coroutines.delay(100L)
            if (micLevel != null && !LyraMotionPolicy.freshMeter(SystemClock.elapsedRealtime(), meterAt)) micLevel = null
        }
    }
    val state = LyraActivityPolicy.visual(listening, decodingVoice, speaking, fmEnabled,
        searching, preparing, sessionReady, generating = sessionStage == LyraSessionStage.VOICE,
        feedback = if (sessionStage == LyraSessionStage.ERROR) LyraVisualState.Error
        else crystalFrame?.takeIf { SystemClock.elapsedRealtime() < it.expiresAtMs }?.state)
    fun toggleFm() { player.service.setLyraAnnouncements(!fmEnabled) }
    if (compact) {
        LyraHoldButton(state, fmEnabled, { query = ""; message = ""; guideOpen = false; open = true }, { toggleFm() }, modifier,
            microphoneLevel = micLevel, onDrag = onCompactDrag, onDragEnd = onCompactDragEnd, opacity = compactOpacity,
            preparing = preparing, visualVisible = !open)
    } else {
        val shape = RoundedCornerShape(22.dp)
        val obscured = com.mochyy.mochymusic.LocalAppContentObscured.current.value
        val pages = rememberPagerState(pageCount = { 2 })
        val examples = remember(es) { LyraCommandGuide.examples.map { if (es) it.es else it.en } }
        var sample by remember { mutableIntStateOf(0) }
        val status = when {
            listening && decodingVoice -> localized("Procesando voz…", "Processing voice…")
            listening -> localized("Escuchando…", "Listening…")
            speaking && fmEnabled -> localized("Lyra presenta", "Lyra introduces")
            sessionStage == LyraSessionStage.ERROR -> localized("Presentación de voz pendiente", "Voice introduction pending")
            sessionStage == LyraSessionStage.VOICE -> localized("Generando voz…", "Generating voice…")
            preparing -> localized("Preparando tu sesión…", "Preparing your session…")
            searching -> localized("Buscando…", "Searching…")
            sessionReady -> localized("Tu sesión está lista", "Your session is ready")
            state == LyraVisualState.Finished -> localized("Presentación finalizada", "Introduction finished")
            state == LyraVisualState.Confirmed -> localized("Petición recibida", "Request received")
            state == LyraVisualState.Error && message.isBlank() -> localized("No se pudo completar", "Could not complete")
            message.isNotBlank() -> message
            !fmEnabled -> localized("Locutor silenciado", "DJ muted")
            else -> localized("Tu asistente musical", "Your music assistant")
        }
        val buttonPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
        val sheen = remember { Brush.verticalGradient(listOf(Color.White.copy(alpha = .11f), Color.Transparent, Color.Black.copy(alpha = .09f))) }
        val cardGlass = qoreAreaGlassEnabled(QoreGlassArea.Cards)
        val ambientGlassState = com.mochyy.mochymusic.LocalAmbientGlassState.current
        Card(modifier = modifier.fillMaxWidth(), shape = shape, colors = CardDefaults.cardColors(containerColor = Color.Transparent)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .then(
                        if (cardGlass) Modifier
                        else Modifier.background(LyraPalette.panel).background(sheen).border(1.dp, LyraPalette.rim, shape)
                    )
            ) {
                if (cardGlass) {
                    QoreBackdropGlassBox(
                        state = ambientGlassState,
                        area = QoreGlassArea.Cards,
                        cornerRadiusDp = 22f,
                        fallbackColor = LyraPalette.ink,
                        obscured = { obscured },
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    // The same glass surface fits both pages, including the taller text at large font scales.
                    HorizontalPager(state = pages, beyondViewportPageCount = 1, pageSpacing = 16.dp,
                        modifier = Modifier.fillMaxWidth()) { page ->
                        val guide = page == 1
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (guide) localized("Comandos", "Commands") else "Lyra", color = Color.White,
                                        style = MaterialTheme.typography.titleLarge)
                                    Text(if (guide) "«${examples[sample]}»" else status, color = LyraPalette.pale,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                LyraEmblem(if (guide) LyraVisualState.Idle else state, Modifier.size(66.dp), micLevel,
                                    preparing = preparing, visible = !open && !obscured && pages.currentPage == page && !guide)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !busy, modifier = Modifier.weight(1f).then(
                                    if (cardGlass) Modifier.border(1.dp, Color.White.copy(alpha = .36f), CircleShape) else Modifier
                                ), contentPadding = buttonPadding,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (cardGlass) LyraPalette.lime.copy(alpha = .88f) else LyraPalette.lime,
                                        contentColor = LyraPalette.ink,
                                    ),
                                    onClick = {
                                        if (guide) { message = ""; guideOpen = true; open = true }
                                        else submit("sorpréndeme")
                                    }) {
                                    Text(if (guide) localized("Ver comandos", "Show commands") else localized("Sorpréndeme", "Surprise me"), maxLines = 1)
                                }
                                Button(enabled = !busy, modifier = Modifier.weight(1f).then(
                                    if (cardGlass) Modifier.qoreNestedGlassWell(CircleShape, LyraPalette.ink.copy(alpha = .82f), QoreGlassArea.Cards) else Modifier
                                ), contentPadding = buttonPadding,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (cardGlass) Color.Transparent else LyraPalette.ink.copy(alpha = .82f),
                                        contentColor = if (cardGlass) Color.White else LyraPalette.pale,
                                    ),
                                    onClick = {
                                        if (guide) sample = (sample + 1) % examples.size
                                        else { query = ""; message = ""; guideOpen = false; open = true }
                                    }) {
                                    Text(if (guide) localized("Otro ejemplo", "Next example") else localized("Pedir música", "Request music"), maxLines = 1)
                                }
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.CenterHorizontally).clip(CircleShape)
                        .clickable(onClickLabel = if (pages.currentPage == 0) localized("Ver comandos", "Show commands") else localized("Volver a Lyra", "Back to Lyra")) {
                            scope.launch { pages.animateScrollToPage(1 - pages.currentPage) }
                        }.padding(horizontal = 16.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(2) { index ->
                            val selected = index == pages.currentPage
                            Box(Modifier.size(if (selected) 17.dp else 5.dp, 5.dp).clip(CircleShape)
                                .background(if (selected) LyraPalette.lime else Color.White.copy(alpha = .45f)))
                        }
                    }
                }
            }
        }
    }
    val djLive by player.service.djLive.collectAsState()
    if (open && djLive.enabled) {
        LaunchedEffect(Unit) { stopVoice() }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(localized("¿Salir de DJ QORE para abrir Lyra?", "Leave DJ QORE to open Lyra?")) },
            confirmButton = {
                TextButton(onClick = { player.service.toggleDjLive() }) {
                    Text(localized("Salir y abrir Lyra", "Leave and open Lyra"))
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text(localized("Cancelar", "Cancel")) }
            },
        )
    } else if (open) {
        val dialogGlass = qoreAreaGlassEnabled(QoreGlassArea.Overlays)
        val dialogShape = RoundedCornerShape(26.dp)
        AlertDialog(
        onDismissRequest = { if (!busy) { stopVoice(); open = false } },
        modifier = if (dialogGlass) {
            Modifier.qoreGlassSurface(
                shape = dialogShape,
                fallback = LyraPalette.ink.copy(alpha = .94f),
                area = QoreGlassArea.Overlays,
                cornerRadiusDp = 26f,
            )
        } else {
            Modifier.border(1.dp, LyraPalette.rim, dialogShape)
        },
        containerColor = if (dialogGlass) Color.Transparent else LyraPalette.ink.copy(alpha = .94f),
        titleContentColor = Color.White,
        textContentColor = LyraPalette.pale,
        shape = dialogShape,
        title = {
            ApplyQoreDialogWindowBlur(QoreGlassArea.Overlays)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                LyraEmblem(if (guideOpen) LyraVisualState.Idle else state, Modifier.size(84.dp), micLevel, preparing = preparing)
                Text(if (guideOpen) localized("Comandos de Lyra", "Lyra commands") else "Lyra", style = MaterialTheme.typography.headlineSmall)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (guideOpen) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 285.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LyraCommandGuide.examples.forEach { example ->
                            Column(Modifier.fillMaxWidth().then(
                                if (dialogGlass) Modifier.qoreNestedGlassWell(RoundedCornerShape(14.dp), Color.White.copy(alpha = .055f), QoreGlassArea.Overlays)
                                else Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .055f))
                            ).clickable {
                                    query = if (es) example.es else example.en
                                    guideOpen = false
                                }.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(if (es) example.es else example.en, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                                Text(if (es) example.purposeEs else example.purposeEn, color = LyraPalette.pale.copy(alpha = .78f), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else {
                Text(localized("¿Qué quieres escuchar?", "What do you want to hear?"))
                OutlinedTextField(value = query, onValueChange = { query = it.take(200) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(localized("Canción, artista o género", "Song, artist or genre")) }, singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = LyraPalette.lime, unfocusedBorderColor = LyraPalette.pale.copy(alpha = .5f),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                Button(enabled = !busy && !decodingVoice, colors = ButtonDefaults.buttonColors(containerColor = LyraPalette.lime, contentColor = LyraPalette.ink),
                    onClick = { requestVoice() }) {
                    Text(when {
                        decodingVoice -> localized("Procesando…", "Processing…")
                        listening -> localized("Terminar", "Finish")
                        else -> localized("Hablar", "Speak")
                    })
                }
                if (listening || searching || preparing || sessionReady || (speaking && fmEnabled) || state.terminal || message.isNotBlank()) Text(when {
                    listening && decodingVoice -> localized("Procesando voz…", "Processing voice…")
                    listening -> localized("Escuchando…", "Listening…")
                    speaking && fmEnabled -> localized("Lyra presenta", "Lyra introduces")
                    sessionStage == LyraSessionStage.ERROR -> localized("Presentación de voz pendiente", "Voice introduction pending")
                    sessionStage == LyraSessionStage.VOICE -> localized("Generando voz…", "Generating voice…")
                    preparing -> localized("Preparando tu sesión…", "Preparing your session…")
                    searching -> localized("Buscando tu música…", "Finding your music…")
                    sessionReady -> localized("Tu sesión está lista", "Your session is ready")
                    state == LyraVisualState.Finished -> localized("Presentación finalizada", "Introduction finished")
                    state == LyraVisualState.Confirmed -> localized("Petición recibida", "Request received")
                    state == LyraVisualState.Error && message.isBlank() -> localized("No se pudo completar", "Could not complete")
                    else -> message
                }, style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !busy && !listening, onClick = { guideOpen = true }) {
                    Text(localized("Ver comandos", "Show commands"), color = LyraPalette.lime)
                }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy && !listening && (guideOpen || query.isNotBlank()), onClick = { if (guideOpen) guideOpen = false else submit(query) }) {
            Text(if (guideOpen) localized("Volver", "Back") else localized("Enviar", "Send"), color = LyraPalette.lime)
        } },
        dismissButton = { TextButton(enabled = !busy, onClick = { stopVoice(); open = false }) { Text(localized("Cerrar", "Close"), color = LyraPalette.pale) } },
        )
    }
}

