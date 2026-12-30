package com.mochyy.mochymusic.ui.player.menu

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.player.SmartCanvasEnabledKey
import com.mochyy.mochymusic.ui.player.SmartCanvasHighQualityKey
import com.mochyy.mochymusic.ui.player.SmartCanvasPolicy
import com.mochyy.mochymusic.ui.player.SmartCanvasPreview
import com.mochyy.mochymusic.ui.player.SmartCanvasStore
import com.mochyy.mochymusic.ui.player.SignaturePlayerPolicy
import com.mochyy.mochymusic.ui.player.video.QualityRow
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.utils.rememberDataSaverActive
import com.mochyy.mochymusic.utils.rememberPreference
import androidx.compose.runtime.collectAsState

@Composable
internal fun SmartCanvasSheet(trackId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val (smart, setSmart) = rememberPreference(SmartCanvasEnabledKey, defaultValue = true)
    val (high, setHigh) = rememberPreference(SmartCanvasHighQualityKey, defaultValue = false)
    val (durationSecStored, setDurationSec) = rememberPreference(
        com.mochyy.mochymusic.ui.player.SmartCanvasDurationSecondsKey,
        defaultValue = 8,
    )
    val durationOption = SmartCanvasPolicy.DurationOption.fromSeconds(durationSecStored)
    val requestedMs = durationOption.ms
    val (backdropStored, setBackdropStored) = rememberPreference(
        com.mochyy.mochymusic.ui.player.SignatureBackdropModeKey,
        com.mochyy.mochymusic.ui.player.SignatureBackdropMode.AUTO.name,
    )
    val backdropMode = com.mochyy.mochymusic.ui.player.SignatureBackdropMode.stored(backdropStored)
    val (_, setPreferredMode) = rememberPreference(
        com.mochyy.mochymusic.ui.player.SmartCanvasAutoPreferenceKey,
        defaultValue = com.mochyy.mochymusic.ui.player.SignatureBackdropMode.AUTO.name,
    )
    fun selectMode(mode: com.mochyy.mochymusic.ui.player.SignatureBackdropMode) {
        if (mode != com.mochyy.mochymusic.ui.player.SignatureBackdropMode.AUTO) setPreferredMode(mode.name)
        setBackdropStored(mode.name)
    }
    val appearance = com.mochyy.mochymusic.ui.theme.LocalQoreAppearance.current
    val saving = rememberDataSaverActive()
    val mode = com.mochyy.mochymusic.ui.player.SignatureBackdropMode.CANVAS
    val connection = com.mochyy.mochymusic.LocalPlayerConnection.current
    val metadata = connection?.mediaMetadata?.collectAsState()?.value?.takeIf { it.id == trackId }
    val permitted = backdropMode == mode && smart && metadata != null &&
        metadata.localUri == null && !trackId.startsWith("LOCAL_") &&
        SignaturePlayerPolicy.liveAllowed(saving, appearance.economy, appearance.motion &&
            com.mochyy.mochymusic.ui.utils.AppMotion.enabled &&
            com.mochyy.mochymusic.ui.utils.AppMotion.durationScale.scaleFactor > 0f)
    val lookup = com.mochyy.mochymusic.ui.player.rememberSongVideoLookup(
        mediaId = trackId,
        title = metadata?.title.orEmpty(),
        artist = metadata?.artists?.joinToString { it.name }.orEmpty(),
        isVideoSong = metadata?.isVideoSong == true,
        enabled = permitted,
        independent = true,
    )
    val video = lookup.video
    val initial = remember(video, requestedMs, SmartCanvasStore.revision) {
        video?.let { SmartCanvasStore.videoClip(context, it, requestedMs) }
    }
    // The preview is another surface of the existing session, not a new visual player.
    DisposableEffect(Unit) {
        SmartCanvasPreview.active = true
        onDispose { SmartCanvasPreview.active = false }
    }
    MenuSheetSurface(onDismiss = onDismiss, wrapHeight = true) { _ ->
        val close = LocalMenuSheetClose.current
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.smart_canvas_title), color = Color.White,
                fontFamily = InterFontFamily, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            QualityRow(
                title = stringResource(R.string.smart_canvas_auto_mode),
                description = stringResource(R.string.smart_canvas_auto_mode_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.AUTO,
                onClick = { selectMode(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.AUTO) },
            )
            Spacer(Modifier.height(8.dp))
            QualityRow(
                title = stringResource(R.string.smart_canvas_no_video),
                description = stringResource(R.string.smart_canvas_no_video_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.COVER,
                onClick = { selectMode(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.COVER) },
            )
            Spacer(Modifier.height(8.dp))
            SmartCanvasPolicy.DurationOption.entries.forEach { opt ->
                QualityRow(
                    title = stringResource(R.string.smart_canvas_duration_option, opt.seconds),
                    description = stringResource(R.string.smart_canvas_automatic_description),
                    selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.CANVAS && smart && durationOption == opt,
                    onClick = {
                        setSmart(true)
                        setDurationSec(opt.seconds)
                        selectMode(mode)
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
            QualityRow(
                title = stringResource(R.string.smart_canvas_original),
                description = stringResource(R.string.smart_canvas_original_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.CANVAS && !smart,
                onClick = {
                    setSmart(false)
                    selectMode(mode)
                },
            )
            Spacer(Modifier.height(8.dp))
            QualityRow(
                title = stringResource(R.string.smart_canvas_full_video),
                description = stringResource(R.string.smart_canvas_full_video_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.VIDEO,
                onClick = { selectMode(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.VIDEO) },
            )
            Spacer(Modifier.height(8.dp))
            QualityRow(title = stringResource(R.string.smart_canvas_high),
                description = stringResource(R.string.smart_canvas_high_description),
                selected = high, onClick = { setHigh(!high) })
            if (backdropMode == mode && smart) {
                if (video == null || initial == null) {
                    Text(stringResource(if (lookup.searching) R.string.smart_canvas_resolving
                        else if (!permitted) R.string.smart_canvas_policy_blocked
                        else R.string.smart_canvas_unavailable), color = Color.White)
                } else {
                    val max = (video.streams.durationMs - requestedMs).coerceAtLeast(0L)
                    var slider by remember(video.videoId, video.streams.durationMs, requestedMs, initial) {
                        mutableFloatStateOf(initial.startMs.toFloat())
                    }
                    var previewStart by remember(video.videoId, video.streams.durationMs, requestedMs, initial) {
                        mutableLongStateOf(initial.startMs)
                    }
                    val range = SmartCanvasPolicy.videoClip(video.streams.durationMs, requestedMs, previewStart)!!
                    var failed by remember(video.videoId, video.selectionRevision, range) { mutableStateOf(false) }
                    var showedFrame by remember(video.videoId, video.selectionRevision, range) { mutableStateOf(false) }
                    Text(stringResource(R.string.smart_canvas_manual), color = Color.White)
                    Box(Modifier.fillMaxWidth().height(140.dp)) {
                        if (!failed) com.mochyy.mochymusic.ui.player.YouTubeVideoBackground(
                            video = video, isPlaying = true, glassState = null, clip = range,
                            preview = true, fit = { 1f }, modifier = Modifier.matchParentSize(),
                            onFailure = { failed = true }, onShowingChange = { showedFrame = it },
                        )
                    }
                    if (failed) Text(stringResource(R.string.smart_canvas_clip_failed), color = Color.White)
                    val displayed = SmartCanvasPolicy.videoClip(video.streams.durationMs, requestedMs, slider.toLong())!!
                    Text(stringResource(R.string.smart_canvas_range, displayed.startMs / 1000.0, displayed.endMs / 1000.0),
                        color = Color.White)
                    if (max > 0L) Slider(value = slider, onValueChange = { slider = it },
                        onValueChangeFinished = { previewStart = slider.toLong() }, valueRange = 0f..max.toFloat())
                    Button(enabled = !failed && showedFrame && slider.toLong() == previewStart, onClick = {
                        SmartCanvasStore.saveVideo(context, video, requestedMs, slider.toLong())
                        close()
                    }) { Text(stringResource(R.string.smart_canvas_save)) }
                    TextButton(onClick = { SmartCanvasStore.resetVideo(context, video, requestedMs) }) {
                        Text(stringResource(R.string.smart_canvas_reset))
                    }
                }
            }
        }
    }
}
