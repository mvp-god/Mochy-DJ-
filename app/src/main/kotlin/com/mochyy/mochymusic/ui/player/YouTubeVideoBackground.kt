// YouTubeVideoBackground.kt

package com.mochyy.mochymusic.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mochyy.mochymusic.ui.component.GlassState
import com.mochyy.mochymusic.ui.player.video.DriveYouTubeVideo
import com.mochyy.mochymusic.ui.player.video.VideoRecoveryPolicy
import com.mochyy.mochymusic.ui.player.video.VisualPlaybackDiagnostics
import com.mochyy.mochymusic.ui.player.video.VideoLoadingIndicator
import com.mochyy.mochymusic.ui.player.video.YouTubeVideoSurface
import com.mochyy.mochymusic.ui.player.video.rememberYouTubeVideoSession
import com.mochyy.mochymusic.ui.utils.rememberSettled

/** how long a song has to stay before its video starts */
private const val VideoSettleMs = 700L


@Composable
internal fun YouTubeVideoBackground(
    video: SongVideo?,
    isPlaying: Boolean,
    // null when nothing mirrors the video, so its picture isn't recorded for nobody
    glassState: GlassState?,
    modifier: Modifier = Modifier,
    // the flagship's moving backdrop following the video's colours
    onFrameColors: ((List<androidx.compose.ui.graphics.Color>) -> Unit)? = null,
    // told when the video's picture is up over the cover, and when it's gone again
    onShowingChange: ((Boolean) -> Unit)? = null,
    // 0 zooms the video to fill, 1 shows all of it with room round it
    onFailure: (() -> Unit)? = null,
    fit: () -> Float = { 0f },
    clip: SmartCanvasPolicy.Clip? = null,
    preview: Boolean = false,
    verifyAutomaticScene: Boolean = false,
) {
    val lifecycle by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (video == null || !lifecycle.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
    // a decoder for every song skipped past ran memory past a gigabyte and got the app killed, so the video waits for the song to stay
    val settledId = rememberSettled(video.videoId, VideoSettleMs) ?: return
    if (settledId != video.videoId) return
    val session = rememberYouTubeVideoSession(settledId)
    val currentOnShowing by rememberUpdatedState(onShowingChange)
    val currentFailure by rememberUpdatedState(onFailure)
    val playing by rememberUpdatedState(isPlaying)
    val economy = com.mochyy.mochymusic.ui.theme.LocalQoreAppearance.current.economy
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // Reuse the existing hysteretic work budget; there is no new thermal sampler.
    fun constrainedNow(): Boolean {
        val pressure = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.pressure(context)
        return pressure.effectiveThermal >= 1 || pressure.saver
    }
    val constrained by androidx.compose.runtime.produceState(
        initialValue = androidx.compose.runtime.remember(context) { constrainedNow() },
        key1 = context,
    ) {
        while (true) {
            value = constrainedNow()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    val high by com.mochyy.mochymusic.utils.rememberPreference(SmartCanvasHighQualityKey, defaultValue = false)
    val cap = if (clip != null && high && !economy && !constrained) 1080
        else VideoRecoveryPolicy.backgroundAutoCap(economy || constrained)
    val driverToken = DriveYouTubeVideo(session, video, isPlaying, autoCap = cap, independentVisual = clip != null || !video.syncWithSong, clip = clip, fullScreen = preview,
        onExhausted = { currentFailure?.invoke() })
    androidx.compose.runtime.LaunchedEffect(session, driverToken) {
        androidx.compose.runtime.snapshotFlow {
            session.hasFrameFor(driverToken) && driverToken != null &&
                com.mochyy.mochymusic.ui.player.video.YouTubeVideoSessions.activeDriver === driverToken
        }.collect { currentOnShowing?.invoke(it) }
    }
    androidx.compose.runtime.DisposableEffect(session, driverToken) { onDispose { currentOnShowing?.invoke(false) } }
    Box(modifier = modifier) {
        YouTubeVideoSurface(
            session = session,
            isPlaying = isPlaying,
            driverToken = driverToken,
            glassState = glassState,
            glassActive = { playing },
            onFrameColors = onFrameColors,
            fit = fit,
            stableBackgroundCrop = true,
            onDarkScene = if (clip != null && verifyAutomaticScene && !preview) ({
                VisualPlaybackDiagnostics.smartCanvasFallback()
                currentFailure?.invoke()
            }) else null,
            modifier = Modifier.fillMaxSize(),
        )
        // the cover shows until the first picture, so only a picture that froze mid-song gets a loader
        VideoLoadingIndicator(
            loading = clip == null && session.hasFrameFor(driverToken) && session.isStalled && driverToken != null &&
                com.mochyy.mochymusic.ui.player.video.YouTubeVideoSessions.activeDriver === driverToken,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}
