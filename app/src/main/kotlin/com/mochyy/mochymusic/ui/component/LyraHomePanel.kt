package com.mochyy.mochymusic.ui.component

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val es = context.resources.configuration.locales[0].language == "es"
    fun localized(spanish: String, english: String) = if (es) spanish else english
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun submit(raw: String) {
        if (busy) return
        val request = LyraCommands.parse(raw) ?: return
        busy = true
        scope.launch {
            try {
                val queue = when (request) {
                    LyraRequest.Resume -> {
                        player.play()
                        null
                    }
                    LyraRequest.Surprise, LyraRequest.Discover -> {
                        val candidates = if (request == LyraRequest.Surprise) familiar.shuffled() + recommendations.shuffled()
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
                            (familiar + recommendations).distinctBy { it.id }.filter {
                                com.mochyy.mochymusic.playback.voice.LyraContextPolicy.matchesGenre(request.query, cache.genreTags(it))
                            }
                        } else emptyList()
                        val picks = LyraHomePicks.select(cached.shuffled(), player.mediaMetadata.value?.id,
                            context.dataStore.get(HideExplicitKey, false), context.dataStore.get(HideVideoSongsKey, false), NotRecommended::blocks)
                        if (picks.isNotEmpty()) ListQueue(title = request.query, items = picks.map(MediaMetadata::toMediaItem), restrictAutoplay = true)
                        else VoicePicker(context.applicationContext, database).queueForLyra(request, familiar + recommendations)
                    }
                }
                if (queue != null) {
                    com.mochyy.mochymusic.playback.dj.LyraSpeechRequests.register(queue, LyraCommands.speechKind(request))
                    player.playQueue(queue)
                }
                message = if (queue != null || request == LyraRequest.Resume)
                    localized("Petición recibida", "Request received")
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
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!heard.isNullOrBlank()) { query = heard; submit(heard) }
        }
    }
    val logoScale by animateFloatAsState(if (busy) 1.12f else 1f, label = "Lyra activity")
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.background(Brush.linearGradient(listOf(Color(0xFF075A39), Color(0xFF267C40), Color(0xFF77751E)))).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(painterResource(R.drawable.ic_lyra_music), contentDescription = null, modifier = Modifier.size(48.dp).scale(logoScale))
                Text("Lyra", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
            Text(localized("Tu asistente musical", "Your music assistant"), color = Color.White, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !busy, onClick = { submit("sorpréndeme") }) {
                    Text(localized("Sorpréndeme", "Surprise me"))
                }
                TextButton(enabled = !busy, onClick = { query = ""; open = true }) {
                    Text(localized("Pedir música", "Request music"))
                }
            }
            if (message.isNotBlank() || busy) Text(
                if (busy) localized("Buscando…", "Searching…") else message,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("Lyra") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it.take(200) },
                    label = { Text(localized("¿Qué quieres escuchar?", "What do you want to hear?")) }, singleLine = true)
                TextButton(enabled = !busy, onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, context.resources.configuration.locales[0].toLanguageTag())
                        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    try { voiceLauncher.launch(intent) }
                    catch (_: Exception) { message = localized("Reconocimiento de voz no disponible", "Speech recognition unavailable") }
                }) { Text(localized("Hablar", "Speak")) }
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !busy && query.isNotBlank(), onClick = { submit(query) }) {
            Text(localized("Reproducir", "Play"))
        } },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text(localized("Cerrar", "Close")) } },
    )
}
