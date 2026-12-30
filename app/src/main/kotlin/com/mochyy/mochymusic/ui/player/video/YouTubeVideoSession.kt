package com.mochyy.mochymusic.ui.player.video

import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import com.mochyy.mochymusic.ui.player.SmartCanvasPolicy
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.mochyy.mochymusic.constants.VideoQuality
import com.mochyy.mochymusic.utils.VideoStreams
import com.mochyy.mochymusic.utils.VideoTrack
import com.mochyy.mochymusic.utils.followAppProxy
import com.mochyy.mochymusic.utils.videoLines
import okhttp3.OkHttpClient
import kotlin.math.abs

// further off than this and the picture jumps to the song instead of catching up
private const val HardSyncMs = 1_200L

// this close counts as in step, so the picture plays at the song's own speed
private const val SettledMs = 40L

// a gap of this many ms is closed by playing about 4% faster or slower
private const val CatchUpMs = 2_500f
private const val MaxNudge = 0.12f

// a seek that hasn't finished loading by now is forgotten, so the next tick may try again
private const val SeekGiveUpMs = 9_000L

// how far ahead of the song a seek may aim to make up for the time the picture takes to load
private const val MaxLeadMs = 3_000L

// how long a session waits for someone else to pick it up after its last view goes, before letting go of the player
private const val LingerMs = 1_500L

// a small buffer: quick to start, light on memory, still enough to ride out a short slowdown
private const val BufferToStartMs = 800
private const val BufferToResumeMs = 1_600


// auto never steps below this, a smaller picture than that isn't worth showing
private const val SmallestStepDown = 360

private val ManifestUri: Uri = Uri.parse("https://www.youtube.com/mochy-video.mpd")

// the youtube video's own thread: building, loading and letting go of a player never lands on a frame
private object YouTubeVideoThread {
    val handler: Handler by lazy { Handler(HandlerThread("YouTubeVideo").apply { start() }.looper) }
}

// one http client for every video, through the shared proxy pool and dispatcher
private object YouTubeVideoHttp {
    val client: OkHttpClient get() = com.mochyy.mochymusic.utils.AppProxy.sharedClient
}

// one youtube video playing without sound, kept in step with the song; the main thread only reads its state and posts to it
@Stable
class YouTubeVideoSession internal constructor(context: Context, val videoId: String) {
    // the first picture is up, so the view can fade in
    var hasFrame by mutableStateOf(false)
        private set
    private var frameDriver by mutableStateOf<Any?>(null)
    internal fun hasFrameFor(token: Any?): Boolean = token != null && hasFrame && frameDriver === token

    // it should be playing but is waiting on the network, so a loader shows
    var isStalled by mutableStateOf(false)
        private set
    var expectsFrame by mutableStateOf(false)
        private set
    var frameRevision by mutableIntStateOf(0)
        private set

    // the size playing right now by youtube's name for it, for "Auto · 720p"
    var playingLines by mutableIntStateOf(0)
        private set

    var aspect by mutableFloatStateOf(0f)
        private set

    // counts up each time the links stop working, so whoever owns the video can fetch new ones
    var failures by mutableIntStateOf(0)
        private set
    // Main-thread attempt identity: pausing/resuming must not restart an already
    // loaded recovery. A network hiccup may recover using the exact same URL.
    internal var loadedRecoveryCount = 0
        private set
    internal var requiresNewSource = false
        private set
    var recoveryExhausted by mutableStateOf(false)
        private set
    var terminalFailed by mutableStateOf(false)
        private set

    // the sizes this video comes in (1080 for 1080p), biggest first
    var sizes by mutableStateOf(emptyList<Int>())
        private set

    // what's loaded, read on the main thread to tell a fresh load from a repeat
    var loaded: VideoStreams? = null
        private set

    private val appContext = context.applicationContext
    private val handler = YouTubeVideoThread.handler
    private val main = Handler(Looper.getMainLooper())

    // everything from here on is only touched on the video thread
    private var player: ExoPlayer? = null
    // every view showing this video, oldest first; the newest gets the picture, and when it goes the one before takes it back
    private val textures = ArrayList<SurfaceTexture>()
    private val surfaces = HashMap<SurfaceTexture, Surface>()
    private val textureDrivers = HashMap<SurfaceTexture, Any?>()
    private var owner: SurfaceTexture? = null

    // the surface the picture goes to now, for reading its colours off the main thread
    @Volatile var frameSurface: Surface? = null
        private set
    private var streams: VideoStreams? = null
    private var quality = VideoQuality.AUTO
    private var autoCap = 1080
    // the biggest size this device's decoder kept up with, lowered when it fails or drops frames on auto
    private var decoderCap = Int.MAX_VALUE
    // the size a whole-file video was loaded at; 0 when the player picks sizes itself
    private var wholeFileLines = 0
    // h264 or the vp9/av1 family past 1080p, whichever the loaded source was built from
    private var loadedFamily: List<VideoTrack>? = null
    private var seekStartedAt = 0L
    private var seekLatencyMs = 600.0
    private var speed = 1f
    @Volatile private var released = false
    private var selectionRevision = Long.MIN_VALUE
    private var frameNotBeforeMs = 0L
    @Volatile private var frameEpoch = 0
    private var attemptSongId: String? = null
    private var visualKey: VisualPlaybackKey? = null
    @Volatile private var activeClip: SmartCanvasPolicy.Clip? = null
    private var loopFrameBaseline = 0
    private fun visualDuration(s: VideoStreams) = activeClip?.lengthMs ?: s.durationMs
    private var independentPlaying = false
    private var endedRestartAttempted = false
    private var lastHardSeek = 0L
    private var lastSongTarget: Long? = null
    private var lastSyncSampleAt = 0L
    private var lastGoodVisualPositionMs = 0L
    private var currentWasRetry = false
    private val renderedFrames = java.util.concurrent.atomic.AtomicInteger()
    private var textureTimestamp = Long.MIN_VALUE
    private var textureToken: Any? = null
    // SurfaceTexture callbacks are main-thread callbacks. No pixel readback or new decoder.
    internal fun onTextureFrame(token: Any, timestamp: Long) {
        if (!ownsDriver(token) || timestamp <= 0L) return
        if (textureToken !== token || textureTimestamp != timestamp) {
            textureToken = token
            textureTimestamp = timestamp
            renderedFrames.incrementAndGet()
            if (activeClip != null) VisualPlaybackDiagnostics.smartCanvasFrame()
        }
    }
    private var recoveryOccurrence: VisualPlaybackKey? = null
    private var loadedOccurrence: VisualPlaybackKey? = null
    @Volatile private var decoderRetired = true
    internal fun hasHealthySource(key: VisualPlaybackKey): Boolean =
        loadedOccurrence == key && !decoderRetired && failures == 0 && !terminalFailed && !recoveryExhausted
    internal fun beginRecoveryOccurrence(key: VisualPlaybackKey) {
        if (recoveryOccurrence == key) return
        recoveryOccurrence = key
        resetRecoveryForVisibleSession()
    }
    private var attemptOccurrence = Long.MIN_VALUE
    private var verificationEpoch = -1
    // Commands posted by a closing player or stale resolver must not cross a handoff.
    @Volatile private var driverOwner: Any? = null
    private var playerDriver: Any? = null
    internal fun ownsDriver(token: Any): Boolean = driverOwner === token && !released
    internal fun activateDriver(token: Any?) {
        driverOwner = token
        handler.post {
            if (driverOwner !== token || released) return@post
            if (token == null) {
                hideSurface()
            } else {
                // Reattach only the texture owned by the selected driver's lease.
                playerDriver = token
                val texture = textures.lastOrNull { textureDrivers[it] === token }
                if (texture != null) showOn(texture) else hideSurface()
            }
        }
    }

    internal fun retireDecoder() = handler.post {
        decoderRetired = true
        // On a different-video handoff, retire this decoder before the next load.
        saveVisualPosition()
        invalidateFrame()
        releasePlayer()
        streams = null
        loadedFamily = null
        wholeFileLines = 0
        publishStall()
    }

    private fun releasePlayer() {
        player?.let {
            it.removeAnalyticsListener(frameWatch)
            it.removeListener(listener)
            it.release()
            VisualPlaybackDiagnostics.playerStopped()
        }
        player = null
        playerDriver = null
        speed = 1f
    }

    private fun saveVisualPosition() {
        val key = visualKey ?: return
        val p = player
        val pos = if (p != null && p.currentPosition > 0L) p.currentPosition else lastGoodVisualPositionMs
        lastGoodVisualPositionMs = pos.coerceAtLeast(0L)
        independentCheckpoints.save(key, lastGoodVisualPositionMs, activeClip?.startMs, activeClip?.endMs)
    }

    private fun applyIndependentPlayback(p: ExoPlayer) {
        setSpeed(p, 1f)
        p.playWhenReady = independentPlaying && owner != null && driverOwner != null
    }

    // Only the driver for this exact selection can change the independent clock.
    fun setIndependentPlayback(token: Any, key: VisualPlaybackKey, playing: Boolean) = handler.post {
        if (!ownsDriver(token) || visualKey != key) return@post
        independentPlaying = playing
        player?.let(::applyIndependentPlayback)
        if (!playing) saveVisualPosition()
    }

    private fun invalidateFrame(keepVisible: Boolean = false) {
        frameNotBeforeMs = SystemClock.elapsedRealtime()
        val epoch = ++frameEpoch
        main.post {
            if (epoch == frameEpoch) {
                if (!keepVisible) {
                    hasFrame = false
                    frameDriver = null
                }
                frameRevision = epoch
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            // A healthy independent video repeats automatically. If a backend reports ENDED
            // anyway, try a same-source loop once before the bounded refresh watchdog.
            if (playbackState == Player.STATE_ENDED && visualKey != null && independentPlaying &&
                owner != null && !endedRestartAttempted) {
                endedRestartAttempted = true
                player?.seekTo(0L)
            }
            if (playbackState == Player.STATE_READY && seekStartedAt != 0L) {
                // learn how long a seek takes on this connection, so the next one aims that far ahead
                val took = SystemClock.elapsedRealtime() - seekStartedAt
                seekLatencyMs = seekLatencyMs * 0.6 + took * 0.4
                seekStartedAt = 0L
            }
            publishStall()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (activeClip != null && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                val frames = renderedFrames.get()
                if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex && frames > loopFrameBaseline) {
                    VisualPlaybackDiagnostics.smartCanvasRenderedLoop()
                }
                loopFrameBaseline = frames
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = publishStall()

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            val token = playerDriver
            val song = attemptSongId
            val epoch = frameEpoch
            if (!VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                VisualPlaybackDiagnostics.lateCallbackDiscarded()
                return
            }
            val ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            val lines = streams?.let { s -> (s.tracks + s.sharpTracks).firstOrNull { it.width == videoSize.width && it.height == videoSize.height } }
                ?.lines ?: videoLines(videoSize.width, videoSize.height)
            VisualPlaybackDiagnostics.resolution(lines)
            main.post {
                if (VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                    aspect = ratio
                    playingLines = lines
                } else VisualPlaybackDiagnostics.lateCallbackDiscarded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val token = playerDriver
            val song = attemptSongId
            val callbackEpoch = frameEpoch
            if (player?.playerError !== error ||
                !VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, callbackEpoch, released)) {
                VisualPlaybackDiagnostics.lateCallbackDiscarded()
                return
            }
            // Preserve the last good visual clock before any error transitions or reloads.
            saveVisualPosition()
            val decoderError = isDecoderError(error)
            val httpStatus = generateSequence(error.cause) { it.cause?.takeUnless { cause -> cause === it } }
                .take(12).filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            VisualPlaybackDiagnostics.errorStatus(httpStatus)
            VisualPlaybackDiagnostics.playerError(decoder = decoderError,
                network = error.errorCode in 2000..2004)
            // Keep the last frame on the same attached texture while recovery is bounded.
            invalidateFrame(keepVisible = owner != null)
            val newEpoch = frameEpoch
            val canDownshift = decoderError && canStepDownNow()
            val disposition = VideoRecoveryPolicy.classifyError(error.errorCode, httpStatus, canDownshift, streams?.isExpired == true)
            if (disposition == VideoRecoveryPolicy.ErrorDisposition.STEP_DOWN_OR_TERMINAL && stepDown()) return
            if (disposition == VideoRecoveryPolicy.ErrorDisposition.TERMINAL ||
                disposition == VideoRecoveryPolicy.ErrorDisposition.STEP_DOWN_OR_TERMINAL) {
                VisualPlaybackDiagnostics.terminalError()
                main.post {
                    if (token != null && VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, newEpoch, released)) {
                        terminalFailed = true
                        stopAfterRecovery(token)
                    } else VisualPlaybackDiagnostics.lateCallbackDiscarded()
                }
                return
            }
            main.post {
                if (token != null && VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, newEpoch, released)) {
                    requiresNewSource = disposition == VideoRecoveryPolicy.ErrorDisposition.RENEW_SOURCE
                    requestRecovery(token)
                } else VisualPlaybackDiagnostics.lateCallbackDiscarded()
            }
        }
    }

    private val frameWatch = object : AnalyticsListener {
        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            // A late callback for a removed texture or previous source is not a valid new frame.
            if (output !== frameSurface || renderTimeMs < frameNotBeforeMs || released || driverOwner == null) {
                VisualPlaybackDiagnostics.lateCallbackDiscarded()
                return
            }
            val epoch = frameEpoch
            val token = playerDriver ?: return
            val song = attemptSongId
            val framesAtFirst = renderedFrames.get()
            val posAtFirst = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
            if (posAtFirst > 0L) lastGoodVisualPositionMs = posAtFirst
            val verifyRetry = currentWasRetry
            endedRestartAttempted = false
            main.post {
                if (VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                    frameDriver = token
                    hasFrame = true
                    failures = VideoRecoveryPolicy.failuresAfterFirstFrame(failures, verifyRetry)
                } else VisualPlaybackDiagnostics.lateCallbackDiscarded()
            }
            if (verifyRetry && verificationEpoch != epoch) {
                verificationEpoch = epoch
                // On pause, wait for a fresh uninterrupted sample rather than declaring
                // an error or clearing the retry budget from a single displayed frame.
                var samplePosition = posAtFirst
                var sampleFrames = framesAtFirst
                val verify = object : Runnable {
                    override fun run() {
                        if (!VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) return
                        val p = player ?: return
                        if (!p.playWhenReady || owner == null) {
                            samplePosition = p.currentPosition.coerceAtLeast(0L)
                            sampleFrames = renderedFrames.get()
                            handler.postDelayed(this, VideoRecoveryPolicy.PostRecoveryProgressWindowMs)
                            return
                        }
                        val posNow = p.currentPosition.coerceAtLeast(0L)
                        if (posNow > 0L) lastGoodVisualPositionMs = posNow
                        val duration = activeClip?.lengthMs ?: streams?.durationMs?.takeIf { it > 0L } ?: p.duration
                        if (VideoRecoveryPolicy.progressedAfterRecovery(samplePosition, posNow, renderedFrames.get() - sampleFrames, duration)) {
                            currentWasRetry = false
                            VisualPlaybackDiagnostics.verifiedRecovery()
                            main.post {
                                if (VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                                    failures = 0
                                    loadedRecoveryCount = 0
                                    requiresNewSource = false
                                }
                            }
                        } else {
                            main.post {
                                if (VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                                    requestRecovery(token, watchdog = true)
                                }
                            }
                        }
                    }
                }
                handler.postDelayed(verify, VideoRecoveryPolicy.PostRecoveryProgressWindowMs)
            }
        }

        // media3 reports drops in batches with the time they piled up over, so a batch this big this fast is a decoder falling behind, not a hiccup
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            if (eventTime.realtimeMs < frameNotBeforeMs || released) return
            VisualPlaybackDiagnostics.droppedFrames(droppedFrames)
            if (driverOwner != null && VideoRecoveryPolicy.shouldStepDown(droppedFrames, elapsedMs)) stepDown()
        }
    }

    // Called on the main thread by the driver/watchdog; the extra terminal count stops refreshes.
    private fun resetRecoveryForVisibleSession() {
        recoveryExhausted = false
        terminalFailed = false
        failures = 0
        loadedRecoveryCount = 0
        requiresNewSource = false
    }

    internal fun stopAfterRecovery(token: Any) {
        if (!ownsDriver(token) || recoveryExhausted) return
        recoveryExhausted = true
        VisualPlaybackDiagnostics.recoveryExhausted()
        retireDecoder()
    }

    fun requestRecovery(token: Any, onlyIfNoFailure: Boolean = false, watchdog: Boolean = false) {
        if (!ownsDriver(token) || recoveryExhausted || (onlyIfNoFailure && failures != 0)) return
        val next = VideoRecoveryPolicy.nextFailure(failures)
        if (watchdog && next != failures) VisualPlaybackDiagnostics.watchdogRecovery()
        failures = next
    }

    internal fun load(
        token: Any,
        streams: VideoStreams,
        quality: VideoQuality,
        autoCap: Int,
        startMs: Long,
        attemptRevision: Long = 0L,
        retry: Boolean = false,
        songId: String = videoId,
        visualKey: VisualPlaybackKey? = null,
        playIndependent: Boolean = false,
        occurrence: Long = 0L,
        clip: SmartCanvasPolicy.Clip? = null,
    ) {
        val key = VisualPlaybackKey(songId, videoId, attemptRevision, occurrence)
        if (!ownsDriver(token) || recoveryExhausted ||
            (streams.isExpired && !hasHealthySource(key))) return
        loadedOccurrence = key
        if (retry) {
            loadedRecoveryCount = failures
            requiresNewSource = false
        }
        if (loaded != streams) {
            loaded = streams
            sizes = streams.sizes
        }
        val hadFrame = hasFrameFor(token)
        handler.post {
            if (!ownsDriver(token)) return@post
            val newAttempt = selectionRevision != attemptRevision || attemptSongId != songId || attemptOccurrence != occurrence
            if (newAttempt) {
                selectionRevision = attemptRevision
                attemptSongId = songId
                attemptOccurrence = occurrence
                decoderCap = Int.MAX_VALUE
                lastHardSeek = 0L
                lastSongTarget = null
                lastSyncSampleAt = 0L
                if (!retry) main.post { if (ownsDriver(token)) failures = 0 }
            }
            val hadPlayer = player != null
            playerDriver = token
            val p = player ?: buildPlayer().also {
                player = it
                decoderRetired = false
                VisualPlaybackDiagnostics.playerStarted()
            }
            val previousKey = this.visualKey
            val clipChanged = activeClip != clip
            val sameVisual = visualKey != null && visualKey == previousKey && !clipChanged
            val keyChanged = visualKey != previousKey || clipChanged
            if (keyChanged) saveVisualPosition()
            val livePos = p.currentPosition.coerceAtLeast(0L)
            val visualPosition = when {
                clipChanged -> (visualKey?.let { independentCheckpoints.position(it, clip?.startMs, clip?.endMs) }
                    ?: 0L).also { lastGoodVisualPositionMs = it }
                sameVisual && hadPlayer && livePos > 0L -> livePos.also { lastGoodVisualPositionMs = it }
                sameVisual && lastGoodVisualPositionMs > 0L -> lastGoodVisualPositionMs
                else -> (visualKey?.let { independentCheckpoints.position(it, clip?.startMs, clip?.endMs) } ?: 0L).also { lastGoodVisualPositionMs = it }
            }
            this.visualKey = visualKey
            activeClip = clip
            independentPlaying = visualKey != null && playIndependent
            if (visualKey != null) applyIndependentPlayback(p)
            // Identical streams are reusable while healthy, but not after a playback error.
            val reusable = p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED && p.playerError == null
            val sameSource = this.streams?.let { old ->
                old.tracks == streams.tracks && old.sharpTracks == streams.sharpTracks && old.headers == streams.headers
            } == true
            if (!clipChanged && (VideoRecoveryPolicy.shouldReuseHealthyIndependent(sameVisual, hadPlayer, reusable, p.playerError != null, sameSource, retry) ||
                !VideoRecoveryPolicy.needsReload(retry, newAttempt || !sameSource,
                    reusable, newAttempt, hadFrame && p.playbackState == Player.STATE_READY))) {
                this.streams = streams
                if (p.playbackState == Player.STATE_READY && p.videoFormat != null && owner != null) {
                    val epoch = frameEpoch
                    val song = attemptSongId
                    main.post {
                        if (VideoRecoveryPolicy.isCallbackCurrent(driverOwner, token, attemptSongId, song, frameEpoch, epoch, released)) {
                            frameDriver = token
                            hasFrame = true
                        }
                    }
                }
                return@post
            }
            currentWasRetry = retry
            if (clip != null) {
                loopFrameBaseline = renderedFrames.get()
                VisualPlaybackDiagnostics.smartCanvasLoad()
            }
            VisualPlaybackDiagnostics.load(independent = visualKey != null, retry = retry,
                restored = visualKey != null && visualPosition > 0L)
            this.streams = streams
            endedRestartAttempted = false
            this.quality = quality
            this.autoCap = autoCap
            applyQuality(p)
            invalidateFrame(keepVisible = !newAttempt && hadFrame && owner != null)
            seekStartedAt = SystemClock.elapsedRealtime()
            val start = if (visualKey != null) VideoRecoveryPolicy.independentStart(visualPosition, visualDuration(streams))
                else VideoRecoveryPolicy.clamp(startMs, streams.durationMs)
            if (retry && sameSource && hadPlayer && !newAttempt && !clipChanged) {
                // Media3 retries the existing MediaSource from its actual position;
                // never discard buffered data or obtain a new catalog URL for a network hiccup.
                if (p.playbackState == Player.STATE_IDLE) {
                    if (visualKey != null && kotlin.math.abs(p.currentPosition - start) > 1_000L) p.seekTo(start)
                    p.prepare()
                } else if (p.playbackState == Player.STATE_ENDED) {
                    p.seekTo(start)
                    p.prepare()
                }
            } else {
                p.setMediaSource(mediaSourceFor(streams), start)
                p.prepare()
            }
            publishStall()
        }
    }

    fun setQuality(token: Any, quality: VideoQuality, autoCap: Int) = handler.post {
        if (!ownsDriver(token) || (this.quality == quality && this.autoCap == autoCap)) return@post
        // A newly selected manual resolution is explicit, not governed by past
        // AUTO drops. A genuine decoder error may still trigger safe fallback.
        if (this.quality != quality && quality != VideoQuality.AUTO) decoderCap = Int.MAX_VALUE
        this.quality = quality
        this.autoCap = autoCap
        val p = player ?: return@post
        val s = streams ?: return@post
        if (activeClip != null && (s.trackFor(capLines())?.let {
                it.lines <= capLines() && SmartCanvasPolicy.qualityAllowed(it.width, it.height, capLines() > 720)
            } != true)) {
            main.post { if (ownsDriver(token)) terminalFailed = true }
            return@post
        }
        applyQuality(p)
        // Do not rebuild a healthy AUTO stream to climb back after a transient constraint.
        // Media3 may adapt within the current family; whole-file upshifts wait for a new selection.
        if (s.isExpired) return@post
        val otherFamily = s.tracksFor(capLines()) !== loadedFamily
        val nextLines = s.trackFor(capLines())?.lines ?: 0
        val currentLines = if (wholeFileLines != 0) wholeFileLines else loadedFamily?.lastOrNull()?.lines ?: 0
        if (quality == VideoQuality.AUTO && nextLines > currentLines && currentLines > 0) return@post
        if (otherFamily || (wholeFileLines != 0 && nextLines != wholeFileLines)) {
            VisualPlaybackDiagnostics.qualityReload()
            if (p.playerError != null) currentWasRetry = true
            invalidateFrame(keepVisible = owner != null)
            seekStartedAt = SystemClock.elapsedRealtime()
            p.setMediaSource(mediaSourceFor(s), VideoRecoveryPolicy.clamp(p.currentPosition, visualDuration(s)))
            p.prepare()
        }
    }

    // where the song says the picture should be (null: wherever it is), read on the main thread just now
    fun sync(token: Any, targetMs: Long?, songSpeed: Float, playing: Boolean) {
        val sampledAt = SystemClock.elapsedRealtime()
        handler.post { if (ownsDriver(token)) syncNow(targetMs, songSpeed, playing, sampledAt) }
    }

    internal fun pause() = handler.post {
        independentPlaying = false
        player?.playWhenReady = false
        saveVisualPosition()
        publishStall()
    }

    fun attach(texture: SurfaceTexture, token: Any?) = handler.post {
        if (released || texture in textures) return@post
        textures.add(texture)
        surfaces[texture] = Surface(texture)
        textureDrivers[texture] = token
        if (token != null && ownsDriver(token)) showOn(texture)
    }

    // waits here, off the main thread, until the decoder lets go of the texture, then hands it back to be freed
    fun detach(texture: SurfaceTexture, onFreed: () -> Unit) = handler.post {
        textures.remove(texture)
        textureDrivers.remove(texture)
        val surface = surfaces.remove(texture)
        if (owner === texture) {
            val next = textures.lastOrNull { driverOwner != null && textureDrivers[it] === driverOwner }
            if (next != null) showOn(next) else hideSurface(surface)
        }
        surface?.release()
        main.post(onFreed)
    }

    private fun hideSurface(current: Surface? = frameSurface) {
        current?.let { player?.clearVideoSurface(it) }
        owner = null
        frameSurface = null
        invalidateFrame()
        player?.playWhenReady = false
        saveVisualPosition()
        publishStall()
    }

    private fun showOn(texture: SurfaceTexture) {
        if (owner === texture) return
        val healthySamePlayer = player?.let { it.playbackState == Player.STATE_READY && it.playerError == null } == true
        invalidateFrame(keepVisible = healthySamePlayer && owner != null)
        owner = texture
        frameSurface = surfaces[texture]
        surfaces[texture]?.let { player?.setVideoSurface(it) }
        if (visualKey != null) player?.let(::applyIndependentPlayback)
        publishStall()
    }

    internal fun release() = handler.post {
        if (released) return@post
        saveVisualPosition()
        released = true
        frameSurface = null
        invalidateFrame()
        releasePlayer()
        surfaces.values.forEach { it.release() }
        surfaces.clear()
        textureDrivers.clear()
        textures.clear()
        owner = null
    }

    private fun buildPlayer(): ExoPlayer =
        // a hardware decoder that won't start (busy, or this tv's can't take the stream) hands over to the next one, it used to leave the ring spinning for good
        ExoPlayer.Builder(appContext, DefaultRenderersFactory(appContext).setEnableDecoderFallback(true))
            .setLooper(handler.looper)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(VideoRecoveryPolicy.VideoMinBufferMs, VideoRecoveryPolicy.VideoMaxBufferMs,
                        BufferToStartMs, BufferToResumeMs)
                    .setTargetBufferBytes(VideoRecoveryPolicy.VideoBufferBytes)
                    .build()
            )
            .build()
            .apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
                // a video shorter than the song starts over rather than freezing on its last frame
                repeatMode = Player.REPEAT_MODE_ONE
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                owner?.let { surfaces[it] }?.let(::setVideoSurface)
                addListener(listener)
                addAnalyticsListener(frameWatch)
            }

    private fun capLines() = minOf(decoderCap, if (quality == VideoQuality.AUTO) autoCap else quality.shortSide)

    private fun isDecoderError(error: PlaybackException) = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

    private fun canStepDownNow(): Boolean {
        val s = streams ?: return false
        if (s.isExpired) return false
        val playing = s.trackFor(capLines())?.lines ?: return false
        return s.sizes.any { it in SmallestStepDown until playing }
    }

    // one size down from what's playing, picked up where the picture was; false with nothing smaller to go to
    private fun stepDown(): Boolean {
        val p = player ?: return false
        val s = streams ?: return false
        if (s.isExpired) return false
        val playing = s.trackFor(capLines())?.lines ?: return false
        val smaller = s.sizes.filter { it in SmallestStepDown until playing }.maxOrNull() ?: return false
        // a size the user picked stays theirs unless the decoder can't play it at all
        if (quality != VideoQuality.AUTO && p.playerError == null) return false
        decoderCap = smaller
        applyQuality(p)
        // a manifest drops the size by itself on the new cap; a failed player, a whole file or another codec has to load again
        if (p.playerError != null || wholeFileLines != 0 || s.tracksFor(capLines()) !== loadedFamily) {
            VisualPlaybackDiagnostics.qualityReload()
            if (p.playerError != null) currentWasRetry = true
            invalidateFrame(keepVisible = owner != null)
            seekStartedAt = SystemClock.elapsedRealtime()
            p.setMediaSource(mediaSourceFor(s), VideoRecoveryPolicy.clamp(p.currentPosition, visualDuration(s)))
            p.prepare()
        }
        return true
    }

    private fun applyQuality(p: ExoPlayer) {
        val s = streams ?: return
        // the biggest track the pick allows is the cap, by its own width and height, since a wide 1080p is only 800 tall
        val top = s.trackFor(capLines())
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(top?.width ?: Int.MAX_VALUE, top?.height ?: Int.MAX_VALUE)
            // exoplayer drops every size bigger than the screen by itself, so a 1080p phone never played 1440p or 4k
            .clearViewportSizeConstraints()
            // a picked size stays put; auto is free to drop when the connection slows and climb back after
            .setForceHighestSupportedBitrate(quality != VideoQuality.AUTO)
            .build()
    }

    private fun mediaSourceFor(s: VideoStreams): MediaSource {
        val source = untrimmedSourceFor(s)
        val clip = activeClip ?: return source
        return ClippingMediaSource(source, clip.startMs * 1000L, clip.endMs * 1000L)
    }

    private fun untrimmedSourceFor(s: VideoStreams): MediaSource {
        val dataSource = OkHttpDataSource.Factory(YouTubeVideoHttp.client).setDefaultRequestProperties(s.headers)
        val family = s.tracksFor(capLines())
        loadedFamily = family
        val manifest = VideoDash.manifest(family, s.durationMs)?.let { xml ->
            runCatching { DashManifestParser().parse(ManifestUri, xml.byteInputStream()) }.getOrNull()
        }
        if (manifest != null) {
            wholeFileLines = 0
            val item = MediaItem.Builder().setUri(ManifestUri).setMimeType(MimeTypes.APPLICATION_MPD).build()
            return DashMediaSource.Factory(dataSource).createMediaSource(manifest, item)
        }
        // youtube only serves this one whole: one size, picked by the quality setting
        val track = s.trackFor(capLines()) ?: s.tracks.first()
        wholeFileLines = track.lines
        return ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(track.url))
    }

    private fun syncNow(targetMs: Long?, songSpeed: Float, playing: Boolean, sampledAt: Long) {
        val p = player ?: return
        if (visualKey != null) {
            // Activity STOP still pauses every player; stale song ticks cannot seek this one.
            if (targetMs == null && !playing) {
                independentPlaying = false
                applyIndependentPlayback(p)
                saveVisualPosition()
            }
            return
        }
        val duration = p.duration
        val now = SystemClock.elapsedRealtime()
        val raw = targetMs?.let { it + if (playing) ((now - sampledAt) * songSpeed).toLong() else 0L }
        // A negative mapped intro may wait; a shorter/exhausted video loops.
        val running = playing && owner != null && (raw == null || duration <= 0L || raw >= 0L)
        if (p.playWhenReady != running) p.playWhenReady = running
        if (raw == null || duration <= 0L || owner == null || p.playbackState == Player.STATE_IDLE) {
            setSpeed(p, songSpeed)
            return
        }
        val expected = VideoRecoveryPolicy.clamp(VideoRecoveryPolicy.synchronizedLoopTarget(raw, duration), duration)
        // waiting for data after a seek or a slowdown: seeking again now throws away what's on its way, which is what froze the picture
        if (p.playbackState == Player.STATE_BUFFERING) {
            if (seekStartedAt != 0L && now - seekStartedAt > SeekGiveUpMs) seekStartedAt = 0L
            return
        }
        val ended = p.playbackState == Player.STATE_ENDED
        val drift = VideoRecoveryPolicy.loopDrift(p.currentPosition, expected, duration)
        val previousTarget = lastSongTarget
        val discontinuity = previousTarget != null && abs(VideoRecoveryPolicy.loopDrift(expected,
            previousTarget, duration)) > (now - lastSyncSampleAt).coerceAtLeast(0L) * 3L + HardSyncMs
        lastSongTarget = expected
        lastSyncSampleAt = now
        if ((abs(drift) > HardSyncMs || (ended && VideoRecoveryPolicy.restartEnded(expected, duration))) &&
            VideoRecoveryPolicy.mayHardSync(now, lastHardSeek, discontinuity)) {
            // Do not aim past the remaining video when recovering from an ended state.
            val lead = if (running && !ended) (seekLatencyMs * songSpeed).toLong().coerceIn(0L, MaxLeadMs) else 0L
            seekStartedAt = now
            lastHardSeek = now
            // Near a loop boundary, seeking to the final frame causes repeat stalls.
            val seekTarget = if (expected + lead < duration) expected + lead else expected
            VisualPlaybackDiagnostics.audioSeek()
            p.seekTo(VideoRecoveryPolicy.clamp(seekTarget, duration))
            setSpeed(p, songSpeed)
            return
        }
        // a small gap closes by playing a touch faster or slower: no seek, no stall
        val nudge = if (!running || abs(drift) < SettledMs) 0f else (-drift / CatchUpMs).coerceIn(-MaxNudge, MaxNudge)
        setSpeed(p, songSpeed * (1f + nudge))
    }

    private fun setSpeed(p: ExoPlayer, value: Float) {
        if (abs(value - speed) < 0.004f) return
        speed = value
        p.setPlaybackSpeed(value)
    }

    private companion object {
        // All instances are driven by the same existing handler, including release and restore.
        val independentCheckpoints = VisualPlaybackCheckpoint()
    }

    private fun publishStall() {
        val p = player
        val expected = p?.playWhenReady == true && owner != null && driverOwner != null
        val stalled = expected && (p?.playbackState == Player.STATE_BUFFERING ||
            p?.playbackState == Player.STATE_IDLE || p?.playbackState == Player.STATE_ENDED)
        main.post {
            expectsFrame = expected
            isStalled = stalled
        }
    }
}

// one session per video, kept a moment after its last view goes, so the player turning into the full video mode keeps the same picture going
object YouTubeVideoSessions {
    private class Entry(val session: YouTubeVideoSession) {
        var users = 0
        var pendingRelease: Runnable? = null
    }

    private val entries = HashMap<String, Entry>()
    private val drivers = VideoDriverArbiter<YouTubeVideoSession>()
    private var selected: VideoDriverArbiter.Driver<YouTubeVideoSession>? = null
    internal var activeDriver by mutableStateOf<Any?>(null)
        private set

    internal fun registerDriver(token: Any, session: YouTubeVideoSession, priority: Int) {
        drivers.register(token, session, priority)
        selectDriver()
    }

    internal fun unregisterDriver(token: Any) {
        drivers.unregister(token)
        selectDriver()
    }

    private fun selectDriver() {
        val next = drivers.selected()
        val old = selected
        if (old?.token === next?.token) return
        selected = next
        if (old?.session !== next?.session) {
            old?.session?.activateDriver(null)
            // Also retire any short-lived mounted/lingering decoder from a different video.
            if (next != null) entries.values.filter { it.session !== next.session }.forEach { it.session.retireDecoder() }
        }
        next?.session?.activateDriver(next.token)
        activeDriver = next?.token
        showing = next?.session
    }

    private val main = Handler(Looper.getMainLooper())

    // the video a view is showing right now, so the player's menu only offers its quality while one plays
    var showing by mutableStateOf<YouTubeVideoSession?>(null)
        private set

    fun acquire(context: Context, videoId: String): YouTubeVideoSession {
        // only one video plays at a time: one left waiting for a hand-over that didn't come goes as another starts
        entries.entries.removeAll { (id, other) ->
            // A still-mounted view can briefly overlap during a player handoff.
            // Never retire its remembered session on the main thread; release it
            // immediately when its last reader disposes if a newer ID is active.
            val idle = id != videoId && other.users == 0
            if (idle) {
                other.pendingRelease?.let(main::removeCallbacks)
                other.session.release()
            }
            idle
        }
        val entry = entries.getOrPut(videoId) { Entry(YouTubeVideoSession(context, videoId)) }
        entry.pendingRelease?.let(main::removeCallbacks)
        entry.pendingRelease = null
        entry.users += 1
        return entry.session
    }

    fun release(session: YouTubeVideoSession) {
        val entry = entries[session.videoId]?.takeIf { it.session === session } ?: return
        entry.users = (entry.users - 1).coerceAtLeast(0)
        if (entry.users > 0) return
        // The grace window exists only to reuse the same video across a UI
        // handoff. Do not retain an idle decoder beside a newer visible video.
        if (showing != null && showing !== session) {
            entry.pendingRelease?.let(main::removeCallbacks)
            entries.remove(session.videoId)
            session.release()
            return
        }
        if (showing === session) showing = null
        val drop = Runnable {
            if (entry.users == 0 && selected?.session !== session && entries[session.videoId] === entry) {
                entries.remove(session.videoId)
                session.release()
            }
        }
        entry.pendingRelease = drop
        main.postDelayed(drop, LingerMs)
    }

    // Called on the activity's main thread when the window stops; pause even composed sessions.
    fun pauseAll() {
        entries.values.forEach {
            it.session.pause()
            // Activity STOP releases the decoder even if the full-screen composition survives.
            it.session.retireDecoder()
        }
    }

    // frees lingering video players straight away when the ui hides instead of waiting out the hand-over window
    fun releaseIdle() {
        main.post {
            entries.entries.removeAll { (_, entry) ->
                val idle = entry.users <= 0 && selected?.session !== entry.session
                if (idle) {
                    entry.pendingRelease?.let(main::removeCallbacks)
                    entry.pendingRelease = null
                    if (showing === entry.session) showing = null
                    entry.session.release()
                }
                idle
            }
        }
    }
}
