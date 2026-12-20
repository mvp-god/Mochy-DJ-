package com.mochyy.mochymusic.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.ui.player.models.TrackInfo
import kotlinx.coroutines.delay

/**
 * Original HiQore terminal-style Canvas. Only facts that the app really has are printed
 * (title, artist, album, local/streamed origin, play state): no invented metrics, and no
 * media decoder. The cursor is the only moving element and blinks only while playing with
 * motion allowed and while this layer is mounted.
 */
internal object QoreTerminalText {
    fun lines(title: String, artist: String, album: String, local: Boolean, playing: Boolean): List<String> =
        buildList {
            add("$ hiqore --now-playing")
            add("title  : ${clean(title)}")
            add("artist : ${clean(artist)}")
            if (album.isNotBlank()) add("album  : ${clean(album)}")
            add("source : ${if (local) "local file" else "stream"}")
            add("state  : ${if (playing) "playing" else "paused"}")
        }

    /** Single line, bounded, no control characters: titles are untrusted text. */
    fun clean(value: String, max: Int = 80): String {
        val flat = value.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
        if (flat.isEmpty()) return "-"
        return if (flat.length > max) flat.take(max - 1) + "…" else flat
    }
}

@Composable
internal fun QoreTerminalBackdrop(
    trackInfo: TrackInfo,
    local: Boolean,
    playing: Boolean,
    animate: Boolean,
    modifier: Modifier = Modifier,
) {
    var cursor by remember { mutableStateOf(true) }
    val blink = playing && animate
    LaunchedEffect(blink) {
        cursor = true
        while (blink) {
            delay(600L)
            cursor = !cursor
        }
    }
    val lines = remember(trackInfo.title, trackInfo.artist, trackInfo.album, local, playing) {
        QoreTerminalText.lines(trackInfo.title, trackInfo.artist, trackInfo.album, local, playing)
    }
    Column(
        modifier = modifier.background(Color(0xFF05100A).copy(alpha = .88f)).padding(horizontal = 24.dp, vertical = 96.dp),
    ) {
        lines.forEach {
            Text(it, color = Color(0xFF7DFFB2), fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = 1)
        }
        Text(
            if (cursor) "$ _" else "$",
            color = Color(0xFF7DFFB2), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
        )
    }
}
