package com.mochyy.mochymusic.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.mochyy.mochymusic.LocalDatabase
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.constants.LyricsHighBloomKey
import com.mochyy.mochymusic.constants.LyricsMotionStyle
import com.mochyy.mochymusic.constants.LyricsMotionStyleKey
import com.mochyy.mochymusic.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.mochyy.mochymusic.lyrics.LyricsUtils
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference
import com.mochyy.mochymusic.viewmodels.LyricsScreenViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The existing synchronized lyric renderer, not a second timeline or provider. */
@Composable
internal fun MochiLyricsOverlay(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val connection = LocalPlayerConnection.current ?: return
    val metadata by connection.mediaMetadata.collectAsState()
    val entity by connection.currentLyrics.collectAsState(initial = null)
    val vm: LyricsScreenViewModel = hiltViewModel()
    LaunchedEffect(metadata?.id) { metadata?.let(vm::ensureLyricsLoaded) }
    val (motionStyle) = rememberEnumPreference(LyricsMotionStyleKey,defaultValue = LyricsMotionStyle.MOTION)
    val (highBloom) = rememberPreference(LyricsHighBloomKey,defaultValue = true)
    val (size) = rememberPreference(CinematicLyricsStyle.SizeKey,defaultValue = CinematicLyricsStyle.DefaultSize)
    val (shadow) = rememberPreference(CinematicLyricsStyle.ShadowKey,defaultValue = CinematicLyricsStyle.DefaultShadow)
    val (initial) = rememberPreference(CinematicLyricsStyle.InitialKey,defaultValue = CinematicLyricsStyle.initialColors.first())
    val (sung) = rememberPreference(CinematicLyricsStyle.SungKey,defaultValue = CinematicLyricsStyle.sungColors.first())
    val current = entity?.takeIf { it.id == metadata?.id }
    val lines = remember(current?.lyrics) {
        val raw = current?.lyrics
        if (raw.isNullOrBlank() || raw == LYRICS_NOT_FOUND) emptyList()
        else LyricsUtils.parseLyricsCached(raw).takeUnless(LyricsUtils::isUnsynced).orEmpty()
    }
    if (lines.isEmpty()) return
    LyricsReadings(lines,metadata?.id,LocalDatabase.current,current)
    val clock = remember(connection) { PlaybackClock(connection) { connection.lyricsOffsetMs.value.toLong() } }
    val index by key(metadata?.id, lines) {
        remember(lines,connection) {
            combine(connection.progressState,connection.lyricsOffsetMs) { progress, offset ->
                MochiOverlayPolicy.activeIndex(lines,progress.position + offset)
            }.distinctUntilChanged()
        }.collectAsState(initial = -1)
    }
    val entry = lines.getOrNull(index)?.takeIf { it.text.isNotBlank() } ?: return
    val shown = rememberShownLyric(entry)
    val backdrop = remember(shadow) { CinematicLyricsStyle.backdropBrush(shadow) }
    Box(modifier.fillMaxWidth().clipToBounds().background(backdrop), contentAlignment = Alignment.Center) {
        key(metadata?.id,index,size,initial,sung,shadow) {
            LyricsGlowLine(
                entry = shown.entry,
                modifier = Modifier.widthIn(max = 600.dp),
                state = LyricsLineState.ACTIVE,
                blurStage = 0,
                positionProvider = clock,
                accentColor = Color.White,
                onClick = onOpen,
                alignment = LyricsAlignment.CENTER,
                subLine = shown.subLine,
                ruby = shown.ruby,
                translation = shown.translation,
                motionStyle = motionStyle,
                highBloom = highBloom,
                waveEnabled = motionStyle.shaded,
                compactOverlay = true,
                overlaySize = CinematicLyricsStyle.size(size),
                overlayInitial = CinematicLyricsStyle.color(initial),
                overlaySung = CinematicLyricsStyle.color(sung),
                overlayShadow = CinematicLyricsStyle.shadowFraction(shadow),
            )
        }
    }
}
