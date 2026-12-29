package com.mochyy.mochymusic.ui.player.video

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.TextureView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.constants.VideoQuality
import com.mochyy.mochymusic.constants.VideoQualityKey
import com.mochyy.mochymusic.ui.component.GlassState
import com.mochyy.mochymusic.ui.component.glassRoot
import com.mochyy.mochymusic.ui.player.LetterboxStabilizer
import com.mochyy.mochymusic.ui.player.SongVideo
import com.mochyy.mochymusic.ui.player.YouTubeVideoUrlCache
import com.mochyy.mochymusic.utils.VideoStreams
import com.mochyy.mochymusic.ui.player.VideoLetterbox
import com.mochyy.mochymusic.ui.player.videoCropTransform
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.toVideoStreams
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// frames are read at this size for bars and edge colours: a 0.7% step per line, and cheap to copy
private const val SampleSize = 144
private const val SampleIntervalMs = 300L
private const val BarZoomMs = 700

// how often the song's place is handed to the video
private const val SyncIntervalMs = 250L

// how wide a strip at each side of the picture its edge colour is taken from
private const val EdgeBand = 0.12f

// the colours at the left and right edges of the picture, for the light round it
@Immutable
data class VideoAmbient(val left: Color, val right: Color)

@Composable
fun rememberYouTubeVideoSession(videoId: String): YouTubeVideoSession {
    val context = LocalContext.current
    val session = remember(videoId) { YouTubeVideoSessions.acquire(context, videoId) }
    DisposableEffect(session) { onDispose { YouTubeVideoSessions.release(session) } }
    return session
}

// keeps a session loaded (fresh links when the old ones stop working) and in step with the song; autoCap is the most auto may pick
@Composable
fun DriveYouTubeVideo(
    session: YouTubeVideoSession,
    video: SongVideo,
    isPlaying: Boolean,
    autoCap: Int,
    independentVisual: Boolean = false,
    fullScreen: Boolean = false,
    onExhausted: (() -> Unit)? = null,
): Any? {
    val playerConnection = LocalPlayerConnection.current ?: return null
    val (quality) = rememberEnumPreference(VideoQualityKey, VideoQuality.AUTO)
    val syncLifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycle by syncLifecycle.currentStateAsState()
    val started = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val running by rememberUpdatedState(isPlaying && started)
    val positionAt by rememberUpdatedState(video.positionAt)
    val inputStreams by rememberUpdatedState(video.streams)
    val currentQuality by rememberUpdatedState(quality)
    val currentAutoCap by rememberUpdatedState(autoCap)
    val currentFailure by rememberUpdatedState(onExhausted)
    val visualKey = if (independentVisual) VisualPlaybackKey(video.songId, video.videoId, video.selectionRevision) else null
    val token = remember(session, video.songId, video.selectionRevision, visualKey, fullScreen) { Any() }
    DisposableEffect(token, started) {
        if (started) YouTubeVideoSessions.registerDriver(token, session, if (fullScreen) 1 else 0)
        onDispose { YouTubeVideoSessions.unregisterDriver(token) }
    }
    val active = YouTubeVideoSessions.activeDriver === token && started
    var streams by remember(token) { mutableStateOf(video.streams) }
    var cooldownUsed by remember(token) { mutableStateOf(false) }
    val timeline = remember(token) { StableVideoTimeline() }

    fun target(songMs: Long): Long? {
        return timeline.target(songMs, streams.durationMs, positionAt, running, SystemClock.elapsedRealtime())
    }

    suspend fun freshStreams(): VideoStreams? {
        val audio = playerConnection.player
        VisualPlaybackDiagnostics.refreshAttempt(audio.currentPosition, audio.duration)
        val result = withTimeoutOrNull(VideoRecoveryPolicy.LookupTimeoutMs) {
            CatalogBackend.resolveVideoStreams(session.videoId).getOrNull()?.toVideoStreams()
        }?.takeIf { !it.isExpired && it.videoId == session.videoId }
        if (result != null && session.ownsDriver(token)) {
            VisualPlaybackDiagnostics.refreshSuccess()
            YouTubeVideoUrlCache.refresh(session.videoId, result)
        }
        return result?.takeIf { session.ownsDriver(token) }
    }

    fun load(source: VideoStreams, retry: Boolean) {
        if (!session.ownsDriver(token) || source.isExpired) return
        streams = source
        session.load(token, source, currentQuality, currentAutoCap,
            if (visualKey == null) target(playerConnection.player.currentPosition) ?: 0L else 0L,
            video.selectionRevision, retry = retry, songId = video.songId, visualKey = visualKey, playIndependent = running)
    }

    // One owner loads once per acquisition. Changing local streams after a refresh no
    // longer restarts a second loading effect or throws away a healthy buffered player.
    LaunchedEffect(token, active, syncLifecycle) {
        if (!active) return@LaunchedEffect
        syncLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (session.recoveryExhausted) session.resetRecoveryForVisibleSession()
            val previous = session.loaded?.takeIf { it.videoId == video.videoId }
            val source = listOfNotNull(previous, inputStreams).maxByOrNull { it.expiresAtMs } ?: inputStreams
            if (!source.isExpired) load(source, retry = false)
            else {
                VisualPlaybackDiagnostics.expiredSource()
                val fresh = freshStreams()
                if (fresh != null) load(fresh, retry = false)
                else session.requestRecovery(token, onlyIfNoFailure = true)
            }
            fun streamUrls(v: VideoStreams): Set<String> =
                (v.tracks.map { it.url } + v.sharpTracks.map { it.url }).toSet()
            // All recovery goes through this single owner (full screen and background).
            snapshotFlow { Triple(session.failures, running, session.terminalFailed) }.collectLatest { (count, playing, terminal) ->
                if (terminal && session.ownsDriver(token)) {
                    session.stopAfterRecovery(token)
                    currentFailure?.invoke()
                    return@collectLatest
                }
                if (!playing || !session.ownsDriver(token)) return@collectLatest
                if (VideoRecoveryPolicy.exhausted(count)) {
                    if (VideoRecoveryPolicy.allowCooldownRetry(true, cooldownUsed)) {
                        delay(VideoRecoveryPolicy.RecoveryCooldownMs)
                        if (!session.ownsDriver(token) || session.failures != count) return@collectLatest
                        cooldownUsed = true
                        session.resetRecoveryForVisibleSession()
                        session.requestRecovery(token)
                    } else {
                        session.stopAfterRecovery(token)
                        currentFailure?.invoke()
                    }
                    return@collectLatest
                }
                if (count !in 1..VideoRecoveryPolicy.MaxRefreshes || session.loadedRecoveryCount == count) return@collectLatest
                delay(VideoRecoveryPolicy.retryBackoffMs(count))
                val failedUrls = streamUrls(streams)
                val refreshed = freshStreams()
                if (!session.ownsDriver(token) || session.failures != count) return@collectLatest
                if (refreshed != null && (!session.requiresNewSource ||
                        !VideoRecoveryPolicy.isSameDeadSource(failedUrls, streamUrls(refreshed)))) {
                    load(refreshed, retry = true)
                } else if (refreshed != null) {
                    // Identical dead CDN URL returned after invalidation: exhaust immediately instead of looping 26 reloads.
                    session.stopAfterRecovery(token)
                    currentFailure?.invoke()
                } else session.requestRecovery(token)
            }
        }
    }

    LaunchedEffect(token, active, quality, autoCap) {
        if (active) session.setQuality(token, quality, autoCap)
    }

    LaunchedEffect(token, active, syncLifecycle) {
        if (!active) return@LaunchedEffect
        syncLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (visualKey != null) {
                snapshotFlow { running }.collect { session.setIndependentPlayback(token, visualKey, it) }
            } else {
                while (isActive && session.ownsDriver(token)) {
                    val player = playerConnection.player
                    session.sync(token, target(player.currentPosition), player.playbackParameters.speed, running)
                    delay(SyncIntervalMs)
                }
            }
        }
    }

    // First-frame/stall watchdog belongs to the same active lease, not two mounted views.
    LaunchedEffect(token, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow {
            Triple(running && (VideoRecoveryPolicy.shouldRecover(session.expectsFrame, session.hasFrame, session.isStalled) ||
                session.failures > 0), session.failures, session.frameRevision)
        }.collectLatest { (waiting, count, revision) ->
            if (!waiting || VideoRecoveryPolicy.exhausted(count)) return@collectLatest
            delay(VideoRecoveryPolicy.recoveryWaitMs(count))
            if (session.ownsDriver(token) && running && session.failures == count && session.frameRevision == revision) {
                session.requestRecovery(token, watchdog = true)
            }
        }
    }
    return token
}

// the session's picture, centre-cropped past any black bars baked into the video; fades in once the first frame is up
@Composable
fun YouTubeVideoSurface(
    session: YouTubeVideoSession,
    isPlaying: Boolean,
    driverToken: Any?,
    modifier: Modifier = Modifier,
    // 0 zooms the picture to fill the view, 1 shows all of it with room round it; anything between eases from one to the other
    fit: () -> Float = { 0f },
    // the most of the picture filling may cut away; a picture that would lose more (upright, square, 4:3) sits whole-ish with room round it instead
    fillMaxLoss: Float = 1f,
    glassState: GlassState? = null,
    glassActive: () -> Boolean = { true },
    keepScreenOn: Boolean = false,
    onAmbient: ((VideoAmbient) -> Unit)? = null,
    // the flagship's moving backdrop, fed four tones from the same frames the bars are read from
    onFrameColors: ((List<Color>) -> Unit)? = null,
    stableBackgroundCrop: Boolean = false,
) {
    val context = LocalContext.current
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val playing by rememberUpdatedState(isPlaying)
    val activeSurface = driverToken != null && YouTubeVideoSessions.activeDriver === driverToken
    val currentOnAmbient by rememberUpdatedState(onAmbient)
    val currentOnFrameColors by rememberUpdatedState(onFrameColors)

    // the view is stretched over the frame and then scaled as a whole, so the texture itself stays the untouched frame the sampling reads
    val textureView = remember(session, driverToken) {
        TextureView(context).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            pivotX = 0f
            pivotY = 0f
            surfaceTextureListener = VideoTexture(session, driverToken)
        }
    }
    val videoFrame = remember(textureView) {
        FrameLayout(context).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            clipChildren = true
            isEnabled = false
            isClickable = false
            isFocusable = false
            addView(textureView)
        }
    }

    // how much of the frame, per side, is black bar the view zooms past
    val barInsetX = remember(session) { Animatable(0f) }
    val barInsetY = remember(session) { Animatable(0f) }
    val cropLock = remember(session) { com.mochyy.mochymusic.ui.player.BackgroundCropLock() }
    var fixedAspect by remember(session) { mutableFloatStateOf(0f) }
    LaunchedEffect(session, stableBackgroundCrop) {
        if (stableBackgroundCrop) {
            val aspect = snapshotFlow { session.aspect }.first { it.isFinite() && it > 0f }
            fixedAspect = com.mochyy.mochymusic.ui.player.BackgroundAspectLock.choose(fixedAspect, aspect)
        }
    }

    val lyraVideoContext = androidx.compose.ui.platform.LocalContext.current
    val surfaceLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session, surfaceLifecycle, activeSurface, textureView) {
        if (!activeSurface) return@LaunchedEffect
        snapshotFlow { session.hasFrameFor(driverToken) }.first { it }
        val sampler = VideoFrameSampler(SampleSize)
        val pixels = IntArray(SampleSize * SampleSize)
        val vertical = LetterboxStabilizer()
        val horizontal = LetterboxStabilizer()
        val zoomSpec = tween<Float>(BarZoomMs, easing = FastOutSlowInEasing)
        var read = false
        // pause PixelCopy GPU readbacks and pixel scanning whenever the app leaves the screen
        surfaceLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                // Once a background's crop is stable, no periodic wakeup or
                // GPU readback is needed until an actual color consumer appears.
                if (stableBackgroundCrop && cropLock.isLocked && currentOnAmbient == null && currentOnFrameColors == null) {
                    snapshotFlow { currentOnAmbient != null || currentOnFrameColors != null }.first { it }
                }
                if (read && !playing) snapshotFlow { playing }.first { it }
                val budget = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(lyraVideoContext)
                delay(if (!budget.extraPrefetch || (stableBackgroundCrop && cropLock.isLocked)) 1200L else SampleIntervalMs)
                if (budget.studioSearches == 0 && (!stableBackgroundCrop || cropLock.isLocked)) continue
                if (stableBackgroundCrop && cropLock.isLocked && currentOnAmbient == null && currentOnFrameColors == null) continue
                // a paused frame never changes, so it's read once and then left alone
                if ((read && !playing) || !textureView.isAvailable || driverToken == null ||
                    !session.ownsDriver(driverToken) || !session.hasFrameFor(driverToken)) continue
                if (!sampler.read(session.frameSurface, textureView)) continue
                read = true

                val wantEdges = currentOnAmbient != null
                val wantTones = currentOnFrameColors != null
                // analyse the frame off the main thread so scanning 20k pixels every 300ms never stalls a 120hz frame
                val (reading, edges, tones) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    sampler.bitmap.getPixels(pixels, 0, SampleSize, 0, 0, SampleSize, SampleSize)
                    val r = VideoLetterbox.analyze(pixels, SampleSize, SampleSize)
                    val e = if (wantEdges) edgeColors(pixels, SampleSize, horizontal.inset, vertical.inset) else null
                    val t = if (wantTones) com.mochyy.mochymusic.ui.player.flagship.ambientTones(pixels, SampleSize, SampleSize, horizontal.inset, vertical.inset) else null
                    Triple(r, e, t)
                }
                val now = SystemClock.uptimeMillis()
                if (stableBackgroundCrop) {
                    cropLock.offer(reading)?.let { (x,y) ->
                        launch { barInsetX.animateTo(x, zoomSpec) }
                        launch { barInsetY.animateTo(y, zoomSpec) }
                    }
                } else {
                    if (vertical.offer(reading.vertical, now)) launch { barInsetY.animateTo(vertical.inset, zoomSpec) }
                    if (horizontal.offer(reading.horizontal, now)) launch { barInsetX.animateTo(horizontal.inset, zoomSpec) }
                }
                if (driverToken != null && session.ownsDriver(driverToken)) {
                    edges?.let { currentOnAmbient?.invoke(it) }
                    tones?.let { currentOnFrameColors?.invoke(it) }
                }
            }
        }
    }

    val currentFit by rememberUpdatedState(fit)
    LaunchedEffect(textureView) {
        snapshotFlow {
            val t = currentFit().coerceIn(0f, 1f)
            fun transform(maxLoss: Float) = videoCropTransform(
                viewWidth = viewSize.width.toFloat(),
                viewHeight = viewSize.height.toFloat(),
                videoAspect = if (stableBackgroundCrop && fixedAspect > 0f) fixedAspect else session.aspect,
                insetX = barInsetX.value,
                insetY = barInsetY.value,
                maxLoss = maxLoss,
            )
            val filled = transform(fillMaxLoss)
            if (t == 0f) filled else filled.lerpTo(transform(0f), t)
        }.collect { transform ->
            textureView.scaleX = transform.scaleX
            textureView.scaleY = transform.scaleY
            textureView.translationX = transform.translationX
            textureView.translationY = transform.translationY
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (session.hasFrameFor(driverToken) && activeSurface) 1f else 0f,
        animationSpec = tween(400),
        label = "youtubeVideoAlpha",
    )

    // a new video brings a new view, the old one goes with its own session
    key(videoFrame) {
        AndroidView(
            factory = { videoFrame },
            // a view anywhere in the window asking for it keeps the screen awake, without touching the app's own keep-awake setting
            update = { it.keepScreenOn = keepScreenOn },
            modifier = modifier
                .onSizeChanged { viewSize = it }
                .graphicsLayer { this.alpha = alpha }
                .then(if (glassState != null) Modifier.glassRoot(glassState, isActive = glassActive) else Modifier),
        )
    }
}

private fun com.mochyy.mochymusic.ui.player.VideoTransform.lerpTo(
    other: com.mochyy.mochymusic.ui.player.VideoTransform,
    t: Float,
) = com.mochyy.mochymusic.ui.player.VideoTransform(
    scaleX = scaleX + (other.scaleX - scaleX) * t,
    scaleY = scaleY + (other.scaleY - scaleY) * t,
    translationX = translationX + (other.translationX - translationX) * t,
    translationY = translationY + (other.translationY - translationY) * t,
)

// hands the view's texture to the session, and only frees it once the decoder has let go of it
private class VideoTexture(private val session: YouTubeVideoSession, private val driverToken: Any?) : TextureView.SurfaceTextureListener {
    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        session.attach(texture, driverToken)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        session.detach(texture) { texture.release() }
        return false
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}

// the average colour of a strip down each side of the picture, inside any bars
internal fun edgeColors(pixels: IntArray, size: Int, insetX: Float, insetY: Float): VideoAmbient {
    val top = (insetY * size).toInt().coerceIn(0, size / 2 - 1)
    val bottom = size - top
    val left = (insetX * size).toInt().coerceIn(0, size / 2 - 1)
    val right = size - left
    val band = ((right - left) * EdgeBand).toInt().coerceAtLeast(2)

    fun average(from: Int, to: Int): Color {
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        for (y in top until bottom step 2) {
            val row = y * size
            for (x in from until to) {
                val c = pixels[row + x]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
                count++
            }
        }
        if (count == 0) return Color.Black
        return Color(red = (r / count).toInt(), green = (g / count).toInt(), blue = (b / count).toInt())
    }
    return VideoAmbient(left = average(left, left + band), right = average(right - band, right))
}
