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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.backend.CanvasBackend
import com.mochyy.mochymusic.constants.KeepCanvasesKey
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import com.mochyy.mochymusic.ui.player.CanvasArtworkPlayer
import com.mochyy.mochymusic.ui.player.CanvasArtworkPlaybackCache
import com.mochyy.mochymusic.ui.player.CanvasRecoveryPolicy
import com.mochyy.mochymusic.ui.player.canvasMimeType
import com.mochyy.mochymusic.ui.player.CanvasVideoCache
import com.mochyy.mochymusic.ui.player.SmartCanvasEnabledKey
import com.mochyy.mochymusic.ui.player.SmartCanvasHighQualityKey
import com.mochyy.mochymusic.ui.player.SmartCanvasPolicy
import com.mochyy.mochymusic.ui.player.SmartCanvasPreview
import com.mochyy.mochymusic.ui.player.SmartCanvasStore
import com.mochyy.mochymusic.ui.player.SignaturePlayerPolicy
import com.mochyy.mochymusic.ui.player.canvasSources
import com.mochyy.mochymusic.ui.player.video.QualityRow
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.utils.rememberDataSaverActive
import com.mochyy.mochymusic.utils.rememberPreference
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    val keep by rememberPreference(KeepCanvasesKey, defaultValue = true)
    val appearance = com.mochyy.mochymusic.ui.theme.LocalQoreAppearance.current
    val saving = rememberDataSaverActive()
    val providerAvailable by CanvasBackend.isAvailable.collectAsState()
    val plan by com.mochyy.mochymusic.modules.graph.AppRoutes.plan.collectAsState()
    val canvasWifiOnly by rememberPreference(com.mochyy.mochymusic.constants.CanvasWifiOnlyKey, defaultValue = true)
    val metered = com.mochyy.mochymusic.utils.rememberMeteredNetwork(canvasWifiOnly)
    val activeSources = canvasSources(context)
    val currentArtwork = CanvasArtworkPlaybackCache.get(trackId, activeSources)
    val source = SmartCanvasPreview.source?.takeIf {
        it.trackId == trackId && CanvasRecoveryPolicy.attempts(currentArtwork?.animated, currentArtwork?.videoUrl)
            .any { attempt -> attempt.url == it.url && canvasMimeType(attempt.url, attempt.fallbackMime) == it.mime }
    }
    fun constrainedNow(): Boolean {
        val pressure = PlaybackWorkBudget.pressure(context)
        return pressure.effectiveThermal >= 1 || pressure.saver
    }
    val constrained by produceState(initialValue = constrainedNow(), key1 = context) {
        while (true) {
            value = constrainedNow()
            kotlinx.coroutines.delay(2_000)
        }
    }
    val permitted = keep && providerAvailable && plan.isLive(com.mochyy.mochymusic.modules.graph.Slot.Canvas) &&
        activeSources.isNotEmpty() && (!canvasWifiOnly || !metered) && SignaturePlayerPolicy.liveAllowed(
            saving, appearance.economy, appearance.motion && com.mochyy.mochymusic.ui.utils.AppMotion.enabled &&
                com.mochyy.mochymusic.ui.utils.AppMotion.durationScale.scaleFactor > 0f) &&
        source != null && SmartCanvasPolicy.qualityAllowed(source.width, source.height,
            high && !constrained)
    var cached by remember(source, permitted) { mutableStateOf(false) }
    var failed by remember(source, permitted) { mutableStateOf(false) }
    LaunchedEffect(source, permitted) {
        if (source != null && permitted) cached = withContext(Dispatchers.IO) {
            CanvasVideoCache.fullyCached(context, source.url, source.mime)
        }
    }
    val preview = source?.takeIf { permitted && cached && !failed && smart && backdropMode.wantsCanvas }
    DisposableEffect(preview) {
        SmartCanvasPreview.active = preview != null
        onDispose { SmartCanvasPreview.active = false }
    }
    MenuSheetSurface(onDismiss = onDismiss, wrapHeight = true) { _ ->
        val close = LocalMenuSheetClose.current
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.smart_canvas_title), color = Color.White,
                fontFamily = InterFontFamily, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            QualityRow(
                title = stringResource(R.string.smart_canvas_no_video),
                description = stringResource(R.string.smart_canvas_no_video_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.COVER,
                onClick = { setBackdropStored(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.COVER.name) },
            )
            Spacer(Modifier.height(8.dp))
            SmartCanvasPolicy.DurationOption.entries.forEach { opt ->
                QualityRow(
                    title = stringResource(R.string.smart_canvas_duration_option, opt.seconds),
                    description = stringResource(R.string.smart_canvas_automatic_description),
                    selected = backdropMode.wantsCanvas && smart && durationOption == opt,
                    onClick = {
                        if (!backdropMode.wantsCanvas) {
                            setBackdropStored(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.CANVAS.name)
                        }
                        setSmart(true)
                        setDurationSec(opt.seconds)
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
            QualityRow(
                title = stringResource(R.string.smart_canvas_original),
                description = stringResource(R.string.smart_canvas_original_description),
                selected = backdropMode.wantsCanvas && !smart,
                onClick = {
                    if (!backdropMode.wantsCanvas) {
                        setBackdropStored(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.CANVAS.name)
                    }
                    setSmart(false)
                },
            )
            Spacer(Modifier.height(8.dp))
            QualityRow(
                title = stringResource(R.string.smart_canvas_full_video),
                description = stringResource(R.string.smart_canvas_full_video_description),
                selected = backdropMode == com.mochyy.mochymusic.ui.player.SignatureBackdropMode.VIDEO,
                onClick = { setBackdropStored(com.mochyy.mochymusic.ui.player.SignatureBackdropMode.VIDEO.name) },
            )
            Spacer(Modifier.height(8.dp))
            QualityRow(title = stringResource(R.string.smart_canvas_high),
                description = stringResource(R.string.smart_canvas_high_description),
                selected = high, onClick = { setHigh(!high) })
            if (preview == null) {
                Text(stringResource(R.string.smart_canvas_unavailable), color = Color.White)
            } else {
                val effectiveLen = minOf(requestedMs, preview.durationMs)
                val max = (preview.durationMs - effectiveLen).coerceAtLeast(0L)
                val initial = remember(preview, requestedMs, SmartCanvasStore.revision) {
                    SmartCanvasStore.load(context, preview, requestedMs)?.startMs
                        ?: SmartCanvasPreview.automaticClip?.takeIf { it.first == preview }?.second?.startMs?.coerceIn(0L, max)
                        ?: (preview.durationMs * .30).toLong().coerceIn(0L, max)
                }
                var slider by remember(preview, requestedMs, initial) { mutableFloatStateOf(initial.toFloat()) }
                var previewStart by remember(preview, requestedMs, initial) { mutableLongStateOf(initial) }
                val range = SmartCanvasPolicy.clip(preview.durationMs, previewStart, requestedMs)!!
                Text(stringResource(R.string.smart_canvas_manual), color = Color.White)
                Box(Modifier.fillMaxWidth().height(140.dp)) {
                    val primary = preview.url.takeIf { canvasMimeType(it) == preview.mime }
                    CanvasArtworkPlayer(primaryUrl = primary, fallbackUrl = preview.url.takeIf { primary == null },
                        isPlaying = true, modifier = Modifier.matchParentSize(), fit = true,
                        previewStartMs = range.startMs, previewEndMs = range.endMs,
                        onFailure = { failed = true })
                }
                val displayed = SmartCanvasPolicy.clip(preview.durationMs, slider.toLong(), requestedMs)!!
                Text(stringResource(R.string.smart_canvas_range, displayed.startMs / 1000.0, displayed.endMs / 1000.0),
                    color = Color.White)
                if (max > 0) Slider(value = slider, onValueChange = { slider = it },
                    onValueChangeFinished = { previewStart = slider.toLong() }, valueRange = 0f..max.toFloat())
                Button(onClick = { SmartCanvasStore.save(context, preview, slider.toLong(), requestedMs); close() }) {
                    Text(stringResource(R.string.smart_canvas_save))
                }
            }
            TextButton(onClick = { SmartCanvasStore.reset(context, trackId); setSmart(true) }) {
                Text(stringResource(R.string.smart_canvas_reset))
            }
        }
    }
}
