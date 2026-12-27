package com.mochyy.mochymusic.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.FxParams
import com.mochyy.mochymusic.crossmix.evaluate
import com.mochyy.mochymusic.crossmix.headroom
import com.mochyy.mochymusic.constants.TransportEffect
import com.mochyy.mochymusic.mixit.MixItScriptEvaluator
import com.mochyy.mochymusic.mixit.MixItSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// the crossmix renderer, one per player and idle as a straight copy except while a transition runs, every effect is placed by the track's own clock so it stays on the beat however late the main thread runs, parameters glide between 32 sample blocks so nothing clicks, and output is always exactly as many frames as went in so the player's position stays true
@UnstableApi
@Suppress("DEPRECATION")
class CrossmixTransitionAudioProcessor : AudioProcessor {

    /** a transition, as one side of it sees it: [anchorMs] is transition beat 0 in this track */
    data class Script(
        val role: CrossmixRole,
        val style: CrossmixStyle,
        val variation: Int,
        val lengthBeats: Float,
        val anchorMs: Double,
        val mediaPerBeatMs: Double,
        /** the track's own beat length, for rhythmic effects (echo time, gates) */
        val musicalBeatMs: Double,
        /** beat after which this side is done: the outgoing side silent, the incoming dry */
        val endBeat: Float,
        // where the track should be when its first buffer arrives and when that was known, checked once against the sink's clock so a stream offset that never arrived can't put the effects minutes out
        val calibrationMs: Double,
        val calibrationNanos: Long,
        /** 0..1 how much the two songs would sing over each other, and so how far their voices get bands of their own */
        val yieldAmount: Float = 0f,
        /** the beat the bass changes hands and the next song lands */
        val swapBeat: Float = lengthBeats,
        // a pause, play or skip fade instead of a song-to-song style: beat runs 0..lengthBeats across transportLengthMs
        val transport: TransportEffect? = null,
        val transportLengthMs: Float = 0f,
        // user-crafted Mix It transition curves and per-track effects
        val mixIt: MixItSpec? = null,
        val energy: Float = 0.65f,
        val vocalSafe: Boolean = false,
        val beatMatched: Boolean = true,
        val performanceMode: Boolean = style.isPerformance,
        val dropPresetId: String? = null,
        val dropGain: Float = 1f,
        val voicePresence: String = "auto",
        val djIntensity: Float = 1f,
        val sessionBaseEnabled: Boolean = false,
    ) {
        val voicePresent get() = voicePresence == "present" ||
            (voicePresence == "auto" && vocalSafe && beatMatched)
    }

    private class ArmedScript(
        val script: Script,
        val generation: Int,
        val preserveDelayAndHistory: Boolean,
        val accent: CrossmixPerformanceAccents?,
        val beatPlayer: CrossmixBeatPlayer?,
        val drop: RenderDrop?,
    ) {
        @Volatile var firstEffectBeat = Float.NaN
        @Volatile var firstDryOverlapBeat = Float.NaN
        val rendered get() = firstEffectBeat.isFinite()
        @Volatile var accentCancelled = false
        @Volatile var beatRendered = false
        @Volatile var wetRendered = false
        val meters = LayerMeters()
    }

    /** PCM evidence for this exact arm only. The director also checks playback and position. */
    val firstEffectBeat: Float get() = armedScript?.firstEffectBeat ?: Float.NaN
    val renderedEffect: Boolean get() = armedScript?.rendered == true
    internal val firstDryOverlapBeat: Float get() = armedScript?.firstDryOverlapBeat ?: Float.NaN

    @Volatile private var armedScript: ArmedScript? = null
    val renderedBeatPlayer get() = armedScript?.beatRendered == true || idleBeatRendered
    val renderedWet get() = armedScript?.wetRendered == true

    /** Normalized PCM amplitude (1 = full scale) after the actual shared/soft limiter.
     * Samples are per channel, and span the current event. Hardware volume is applied later. */
    data class MeterSnapshot(val rms: Float, val peak: Float, val samples: Long)
    data class LayerTelemetry(val dry: MeterSnapshot, val wet: MeterSnapshot, val beat: MeterSnapshot,
                              val drop: MeterSnapshot, val master: MeterSnapshot)
    private class LayerMeters {
        val dry = CrossmixMasterBalance.Meter()
        val wet = CrossmixMasterBalance.Meter()
        val beat = CrossmixMasterBalance.Meter()
        val drop = CrossmixMasterBalance.Meter()
        val master = CrossmixMasterBalance.Meter()
        private fun CrossmixMasterBalance.Meter.snapshot() = MeterSnapshot(rms, peak, samples)
        fun snapshot() = LayerTelemetry(dry.snapshot(), wet.snapshot(), beat.snapshot(), drop.snapshot(), master.snapshot())
    }
    @Volatile private var idleMeters = LayerMeters()
    @Volatile private var beatBusMeters = LayerMeters()
    @Volatile private var sessionDropBusMeters = LayerMeters()
    @Volatile private var previewBusMeters = LayerMeters()
    @Volatile private var outputGain = 1f
    /** True only for a live DJ QORE session. The nominal trim must use the calibrated path. */
    @Volatile internal var dynamicSessionMixer = false
    @Volatile internal var sessionBase: QoreSessionBase? = null
    private var baseGain = 0f
    private var baseDryPower = .025f
    /** Live 3-bus mixer settings updated from UI/Service without re-arming or flushing. */
    @Volatile var mixerSettings: com.mochyy.mochymusic.crossmix.QoreDjMixerSettings =
        com.mochyy.mochymusic.crossmix.QoreDjMixerSettings.Default
    /** Same final sink gain as music, including mute, FM and normalization.
     * Meter values estimate the contribution sent to the platform mixer, not speaker SPL. */
    fun setOutputGain(gain: Float) { outputGain = if (gain.isFinite()) gain.coerceAtLeast(0f) else 0f }

    fun layerTelemetry(): LayerTelemetry = (armedScript?.meters ?: idleMeters).snapshot()

    private class IdleBeat(val token: Long, val anchorFrame: Double, val beatFrames: Double,
                           val pulseCount: Int, val pattern: String, val intensity: Float,
                           val vocalSafe: Boolean, val isPreview: Boolean,
                           val previewMode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode,
                           val player: CrossmixBeatPlayer) {
        var power = 0.04f
        var lastFrame = Double.NEGATIVE_INFINITY
        var smoothedGain = 0f
        @Volatile var done = false
        @Volatile var rendered = false
        @Volatile var nominalGain = 1f
        @Volatile var effectiveGain = 1f
        @Volatile var limiterRedDb = 0f
        @Volatile var framesProcessed = 0L
    }
    @Volatile private var idleBeat: IdleBeat? = null
    @Volatile private var previewBeat: IdleBeat? = null
    @Volatile private var lastBeatToken = 0L
    @Volatile private var lastBeatPattern: String? = null
    val idleBeatActive get() = idleBeat?.done == false || previewBeat?.done == false
    val idleBeatRendered get() = idleBeat?.rendered == true

    /** Anchor is a measured pulse in source-media time. The processor is upstream of Sonic
     * so both music and the generated phrase undergo the exact same speed changes. */
    fun scheduleIdleBeat(token: Long, anchorMediaMs: Double, beatMs: Double, pulseCount: Int = 32,
                         pattern: String = "club", energy: Float = .65f, vocalSafe: Boolean = false,
                         intensity: Float = 1f): Boolean {
        if (armedScript != null || !canRender || !anchorMediaMs.isFinite() || anchorMediaMs < 0 ||
            beatMs !in 200.0..1500.0 || pulseCount !in 8..64 || !intensity.isFinite() || intensity <= 0f) return false
        if (idleBeat?.token == token) return false
        val rate = sampleRate
        val player = CrossmixBeatPlayer.prepare(CrossmixRole.Incoming, CrossmixStyle.ClubSweep,
            rate, beatMs, energy, vocalSafe) ?: return false
        synchronized(dspLock) {
            if (armedScript != null || rate != sampleRate || idleBeat?.done == false) return false
            idleBeat = IdleBeat(token, anchorMediaMs * rate / 1000.0, beatMs * rate / 1000.0,
                pulseCount, pattern.lowercase(), intensity.coerceIn(0f, 1.5f), vocalSafe,
                isPreview = false, previewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
                player = player)
            lastBeatToken = token
            lastBeatPattern = pattern.lowercase()
            beatBusMeters = LayerMeters()
            idleMeters = LayerMeters()
        }
        return true
    }
    fun cancelIdleBeat() { idleBeat = null }

    // Live FX preview state (real echo/filter/scratch modulation on current deck PCM without needing B).
    private class FxPreviewState(
        val token: Long,
        val style: CrossmixStyle,
        val mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode,
        val totalFrames: Long,
        val rate: Int,
        val automatic: Boolean = false,
        /** Musical period is in source PCM time; AudioTrack applies speed later. */
        val beatFrames: Int? = null,
        val anchorFrame: Double? = null,
    ) {
        val echoL = FloatArray((rate * if (automatic) 1.6f else 1.1f).toInt().coerceAtLeast(256))
        val echoR = FloatArray(echoL.size)
        fun delayed(buffer: FloatArray, requested: Int): Float {
            val delay = requested.coerceIn(1, buffer.size - 1)
            return if (historyFrames < delay.toLong()) 0f else buffer[(cursor - delay + buffer.size) % buffer.size]
        }
        var cursor = 0
        var frame = 0L
        var historyFrames = 0L
        val rollL = FloatArray(if (automatic && style == CrossmixStyle.LoopRoll) (beatFrames ?: 0) / 2 + 1 else 0)
        val rollR = FloatArray(rollL.size)
        var rollSize = 0
        var rollOffset = 0
        var lpL = 0f
        var lpR = 0f
        @Volatile var done = false
        @Volatile var rendered = false
    }
    @Volatile private var fxPreview: FxPreviewState? = null
    val fxPreviewActive get() = fxPreview?.done == false
    @Volatile internal var audibleIdleFxToken: Long? = null
        private set
    internal fun cancelAutomaticFx() {
        if (fxPreview?.automatic == true) fxPreview = null
    }

    /** Reuse the single-deck effect engine, never a preview event. Allocation is
     * bounded and happens on the director thread before PCM processing. */
    internal fun scheduleAutomaticFx(token: Long, style: CrossmixStyle, beatMs: Double?,
                                     anchorMs: Double): Boolean {
        if (!canRender || !clockValid || outputGain <= 0f || mixerSettings.effectiveFxDepth <= 0f ||
            style !in listOf(CrossmixStyle.LoopRoll, CrossmixStyle.EchoOut, CrossmixStyle.FilterSweep, CrossmixStyle.Backspin) ||
            !anchorMs.isFinite() || anchorMs < 0 || style == CrossmixStyle.LoopRoll && beatMs == null) return false
        val rate = sampleRate
        val period = beatMs?.takeIf { it.isFinite() && it in 200.0..1500.0 }
            ?.let { sourceBeatFrames(it, rate) }
        if (style == CrossmixStyle.LoopRoll && period == null) return false
        val sourceDuration = if (period != null) period * 4L
            else (rate * 2.4).toLong()
        synchronized(dspLock) {
            if (sampleRate != rate || armedScript != null || openingActive || idleBeatActive) return false
            fxPreview = FxPreviewState(token, style, com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
                sourceDuration, rate, automatic = true, beatFrames = period, anchorFrame = anchorMs * rate / 1000.0)
            idleMeters = LayerMeters()
        }
        return true
    }

    // The first song may not have a format yet. Prepare the original clip outside the callback.
    @Volatile private var opening: RenderDrop? = null
    @Volatile private var previewClip: RenderDrop? = null
    @Volatile private var lastOpeningToken: Long? = null
    private var lastPreviewToken: Long? = null
    private var openingIsPreview = false
    private var openingFrame = 0L
    private var previewFrame = 0L
    private var openingIntensity = 1f
    private var previewIntensity = 1f
    @Volatile private var previewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC
    @Volatile private var previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.IDLE
    @Volatile private var previewReason: String? = null
    @Volatile private var previewLabel: String? = null
    @Volatile private var previewNominalGain = 1f
    @Volatile private var previewEffectiveGain = 1f
    @Volatile private var previewLimiterRedDb = 0f
    @Volatile private var previewFramesProcessed = 0L
    @Volatile private var sessionDropStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.IDLE
    @Volatile private var sessionDropNominalGain = 1f
    @Volatile private var sessionDropEffectiveGain = 1f
    @Volatile private var sessionDropLimiterRedDb = 0f
    @Volatile private var sessionDropFrames = 0L
    private var dryEnvPower = 0.045f
    private var smoothedDryDuck = 1f
    private var smoothedDropGain = 1f

    val openingActive get() = opening?.complete == false || previewClip?.complete == false || fxPreviewActive
    fun openingRenderedFor(token: Long) = lastOpeningToken == token
    internal val audibleIdleDropToken: Long? get() = lastOpeningToken
    private val observedDrop get() = when {
        armedScript?.script?.performanceMode == true -> armedScript?.drop
        previewClip != null && openingIsPreview -> previewClip
        else -> opening
    }
    val renderedDropId get() = observedDrop?.takeIf { it.outputPeak > 0.001f }?.preset?.id
    /** Automatic session/transition drop only — never polluted by manual UI preview clicks. */
    val sessionDropId get() = when {
        armedScript?.script?.performanceMode == true -> armedScript?.drop?.takeIf { it.outputPeak > 0.001f }?.preset?.id
        else -> opening?.takeIf { it.outputPeak > 0.001f }?.preset?.id
    }
    val sessionDropRms get() = if (sessionDropId != null) (if (armedScript?.script?.performanceMode == true) armedScript?.drop?.outputRms else opening?.outputRms) ?: 0f else 0f
    val sessionDropPeak get() = if (sessionDropId != null) (if (armedScript?.script?.performanceMode == true) armedScript?.drop?.outputPeak else opening?.outputPeak) ?: 0f else 0f
    val lastPreviewDropId get() = previewClip?.takeIf { it.outputPeak > 0.001f }?.preset?.id
    val lastPreviewRms get() = previewClip?.outputRms ?: 0f
    val lastPreviewPeak get() = previewClip?.outputPeak ?: 0f
    val idleBeatPattern get() = idleBeat?.takeIf { it.rendered }?.pattern ?: lastBeatPattern?.takeIf { beatBusMeters.beat.peak > 0.001f }
    val dropRms get() = observedDrop?.outputRms ?: 0f
    val dropPeak get() = observedDrop?.outputPeak ?: 0f

    fun beatBusTelemetry(): com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry {
        val m = beatBusMeters
        val base = sessionBase
        if (base != null) return com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry(
            status = if (m.beat.peak > .001f) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED,
            token = base.token,
            label = "base",
            activeRms = m.beat.activeRms,
            peak = m.beat.peak,
            dryRms = m.dry.rms,
            nominalGain = baseGain,
            effectiveGain = baseGain,
            framesProcessed = base.framesRendered,
        )
        val b = idleBeat
        val status = when {
            b != null && !b.done && b.rendered -> com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
            b != null && !b.done -> com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
            m.beat.peak > 0.001f -> com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE
            else -> com.mochyy.mochymusic.crossmix.QoreDjEventStatus.IDLE
        }
        return com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry(
            status = status,
            token = b?.token ?: lastBeatToken,
            label = b?.pattern ?: lastBeatPattern,
            activeRms = m.beat.activeRms,
            peak = m.beat.peak,
            dryRms = m.dry.rms,
            nominalGain = b?.nominalGain ?: 1f,
            effectiveGain = b?.effectiveGain ?: 1f,
            limiterReductionDb = b?.limiterRedDb ?: 0f,
            framesProcessed = b?.framesProcessed ?: m.beat.samples,
        )
    }

    fun sessionDropBusTelemetry(): com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry {
        val m = sessionDropBusMeters
        val id = sessionDropId
        return com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry(
            status = if (id != null && sessionDropStatus == com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERED)
                com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE else sessionDropStatus,
            token = opening?.token ?: 0L,
            label = id,
            activeRms = m.drop.activeRms,
            peak = m.drop.peak,
            dryRms = m.dry.rms,
            nominalGain = sessionDropNominalGain,
            effectiveGain = sessionDropEffectiveGain,
            limiterReductionDb = sessionDropLimiterRedDb,
            framesProcessed = sessionDropFrames,
        )
    }

    fun previewBusTelemetry(): com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry {
        val m = previewBusMeters
        val activeRms = maxOf(m.drop.activeRms, m.beat.activeRms, m.wet.activeRms)
        val peak = maxOf(m.drop.peak, m.beat.peak, m.wet.peak)
        return com.mochyy.mochymusic.crossmix.QoreDjBusTelemetry(
            status = previewStatus,
            token = lastPreviewToken ?: 0L,
            label = previewLabel,
            activeRms = activeRms,
            peak = peak,
            dryRms = m.dry.rms,
            nominalGain = previewNominalGain,
            effectiveGain = previewEffectiveGain,
            limiterReductionDb = previewLimiterRedDb,
            framesProcessed = previewFramesProcessed,
            reason = previewReason,
        )
    }

    fun scheduleOpening(token: Long, presetId: String = "dj_1", intensity: Float = 1f): Boolean =
        scheduleClip(token, presetId, intensity, false, com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC)

    fun schedulePreview(
        token: Long,
        presetId: String,
        intensity: Float = 1f,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean = scheduleClip(token, presetId, intensity, true, mode)

    fun schedulePreviewBeat(
        token: Long,
        pattern: String = "club",
        beatMs: Double = 480.0,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean {
        previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.REQUESTED
        previewLabel = "beat:$pattern"
        if (mixerSettings.beatMuted) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "muted_output"
            return false
        }
        if (!canRender) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "route_incompatible_format"
            return false
        }
        if (armedScript != null) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "mixing_in_progress"
            return false
        }
        if (outputGain <= 0f) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "muted_output"
            return false
        }
        val rate = sampleRate
        val clampedBeat = beatMs.coerceIn(320.0, 800.0)
        val player = CrossmixBeatPlayer.prepare(CrossmixRole.Incoming, CrossmixStyle.ClubSweep, rate, clampedBeat, 0.78f, false)
            ?: run {
                previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
                previewReason = "invalid_beat_format"
                return false
            }
        synchronized(dspLock) {
            previewClip = null
            fxPreview = null
            lastPreviewToken = token
            previewMode = mode
            previewReason = null
            previewFramesProcessed = 0L
            previewBusMeters = LayerMeters()
            previewBeat = IdleBeat(
                token = token,
                anchorFrame = if (clockValid) mediaFrame else 0.0,
                beatFrames = clampedBeat * rate / 1000.0,
                pulseCount = 8,
                pattern = pattern.lowercase(),
                intensity = 1f,
                vocalSafe = false,
                isPreview = true,
                previewMode = mode,
                player = player,
            )
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
        }
        return true
    }

    fun schedulePreviewFx(
        token: Long,
        style: CrossmixStyle = CrossmixStyle.EchoOut,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean {
        previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.REQUESTED
        previewLabel = "fx:${style.name}"
        if (mixerSettings.effectiveFxDepth <= 0f) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "muted_output"
            return false
        }
        if (!canRender) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "route_incompatible_format"
            return false
        }
        if (armedScript != null) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "mixing_in_progress"
            return false
        }
        if (outputGain <= 0f) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "muted_output"
            return false
        }
        val rate = sampleRate
        synchronized(dspLock) {
            previewClip = null
            previewBeat = null
            lastPreviewToken = token
            previewMode = mode
            previewReason = null
            previewFramesProcessed = 0L
            previewBusMeters = LayerMeters()
            fxPreview = FxPreviewState(token, style, mode, totalFrames = (rate * 2.4).toLong(), rate = rate)
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
        }
        return true
    }

    internal fun previewSessionBase(token: Long, mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode): Boolean {
        val base = sessionBase ?: return false
        if (!canRender || outputGain <= 0f || mixerSettings.beatMuted) return false
        base.previewToken = token
        base.previewSolo = mode == com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.SOLO
        base.previewUntil = base.framesRendered + (base.nativeLoop.periodMs * 16 * sampleRate / 1000).toLong()
        previewLabel = "base"
        lastPreviewToken = token
        previewFramesProcessed = 0L
        previewReason = null
        previewBusMeters = LayerMeters()
        previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
        return true
    }

    fun stopPreview() {
        synchronized(dspLock) {
            val hadBasePreview = sessionBase?.let { it.previewUntil > it.framesRendered } == true
            sessionBase?.previewUntil = 0L
            val hadActive = hadBasePreview || previewClip?.complete == false || previewBeat?.done == false || fxPreview?.done == false
            previewClip = null
            previewBeat = null
            fxPreview = null
            if (hadActive) {
                previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.CANCELLED
                previewReason = "user_stopped"
            }
        }
    }

    private fun scheduleClip(
        token: Long,
        presetId: String,
        intensity: Float,
        preview: Boolean,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode,
    ): Boolean {
        if (preview) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.REQUESTED
            previewLabel = presetId
        }
        if (!intensity.isFinite() || intensity <= 0f) {
            if (preview) { previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED; previewReason = "invalid_intensity" }
            return false
        }
        if (outputGain <= 0f || (preview && mixerSettings.dropMuted)) {
            if (preview) { previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED; previewReason = "muted_output" }
            return false
        }
        if (preview && !canRender) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "route_incompatible_format"
            return false
        }
        if (preview && armedScript != null) {
            previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
            previewReason = "mixing_in_progress"
            return false
        }
        val preset = CrossmixDjDrops.bank.firstOrNull { it.id == presetId } ?: run {
            if (preview) { previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED; previewReason = "invalid_preset" }
            return false
        }
        val prepared = RenderDrop(preset, token, 0, 48_000)
        if (prepared.complete) {
            if (preview) {
                previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.FAILED
                previewReason = "audio_file_unavailable"
            }
            return false
        }
        synchronized(dspLock) {
            if (preview) {
                if (previewClip?.complete == false || lastPreviewToken == token) return false
                previewBeat = null
                fxPreview = null
                lastPreviewToken = token
                openingIsPreview = true
                previewMode = mode
                previewFrame = 0L
                previewIntensity = intensity.coerceIn(0f, 1.5f)
                previewClip = prepared
                previewReason = null
                previewFramesProcessed = 0L
                previewBusMeters = LayerMeters()
                idleMeters = LayerMeters()
                previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
            } else {
                if (opening?.complete == false || lastOpeningToken == token) return false
                openingIsPreview = false
                openingFrame = 0L
                openingIntensity = intensity.coerceIn(0f, 1.5f)
                opening = prepared
                sessionDropFrames = 0L
                sessionDropBusMeters = LayerMeters()
                idleMeters = LayerMeters()
                sessionDropStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.ARMED
            }
        }
        return true
    }

    fun cancelOpening() {
        opening = null
        previewClip = null
        previewBeat = null
        fxPreview = null
    }

    private fun mixIdleLayers(output: ByteBuffer, frames: Int, allowBeat: Boolean = true) {
        val autoClip = opening?.takeUnless { it.complete }
        val manClip = previewClip?.takeUnless { it.complete }
        val activeClip = manClip ?: autoClip
        val clipIsManual = manClip != null
        val autoPhrase = if (allowBeat && clockValid) idleBeat?.takeUnless { it.done } else null
        val manPhrase = previewBeat?.takeUnless { it.done }
        val activePhrase = manPhrase ?: autoPhrase
        val fxPrev = fxPreview?.takeUnless { it.done }
        if (sampleRate <= 0) return
        if (activeClip == null && activePhrase == null && fxPrev == null) {
            if (dynamicSessionMixer) limitIdleOutput(output, 0, frames * channels * 2)
            return
        }

        val liveSettings = mixerSettings
        val meters = idleMeters
        var offset = 0
        val powerStep = 1f / (0.12f * sampleRate)
        val duckAttack = 1f / (0.018f * sampleRate)
        val duckRelease = 1f / (0.14f * sampleRate)
        val gainSmooth = 1f / (0.030f * sampleRate)
        val soloActive = (clipIsManual || manPhrase != null || fxPrev?.automatic == false) &&
            previewMode == com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.SOLO
        // The DJ QORE default (0 dB trim) must use dynamic calibration too.
        // Keep the legacy path only for callers outside a live session.
        val useDynamicBeat = activePhrase != null && (
            dynamicSessionMixer || activePhrase.isPreview ||
                liveSettings.beatTrimDb != 0f ||
                liveSettings.beatMuted ||
                !liveSettings.autoBalance ||
                soloActive
            )

        for (i in 0 until frames) {
            if ((activeClip == null || activeClip.complete) &&
                (activePhrase == null || activePhrase.done) &&
                (fxPrev == null || fxPrev.done)) break
            val dryL = output.getShort(offset) / 32768f
            val dryR = if (channels == 2) output.getShort(offset + 2) / 32768f else dryL
            dryEnvPower += ((dryL * dryL + dryR * dryR) * 0.5f - dryEnvPower) * powerStep
            val localDryRms = sqrt(dryEnvPower).coerceAtLeast(0.05f)

            var beatHit = 0f
            if (activePhrase != null && !activePhrase.done) {
                val relative = if (activePhrase.isPreview) {
                    activePhrase.framesProcessed.toDouble()
                } else {
                    mediaFrame + i - activePhrase.anchorFrame
                }
                if (relative >= activePhrase.beatFrames * activePhrase.pulseCount) {
                    activePhrase.done = true
                    if (activePhrase.isPreview) {
                        previewStatus = if (activePhrase.rendered) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE
                        else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERED
                    }
                }
                if (relative >= 0.0 && !activePhrase.done && (activePhrase.isPreview || relative > activePhrase.lastFrame)) {
                    activePhrase.power += ((dryL * dryL + dryR * dryR) * .5f - activePhrase.power) * powerStep
                    val pulse = floor(relative / activePhrase.beatFrames).toLong()
                    val local = ((relative - pulse * activePhrase.beatFrames)).roundToInt()
                    val nominal = (activePhrase.beatFrames).roundToInt().toLong()
                    val sampleIdx = pulse * nominal + local.coerceAtMost((nominal - 1).toInt())
                    if (useDynamicBeat) {
                        val raw = activePhrase.player.phraseRawSample(sampleIdx, activePhrase.pulseCount, activePhrase.pattern)
                        val targetRelDb = when {
                            activePhrase.isPreview && soloActive -> 3.0f
                            activePhrase.isPreview -> 1.5f
                            activePhrase.vocalSafe -> -3.5f
                            else -> -1.0f
                        }
                        val targetGain = CrossmixMasterBalance.dynamicBusGain(
                            dryRms = localDryRms,
                            sampleActiveRms = activePhrase.player.activeHitRms,
                            targetRelDb = targetRelDb,
                            trimDb = liveSettings.beatTrimDb,
                            autoBalance = liveSettings.autoBalance,
                            muted = liveSettings.beatMuted,
                        ) * activePhrase.intensity
                        if (activePhrase.smoothedGain == 0f && targetGain > 0f) activePhrase.smoothedGain = targetGain
                        activePhrase.smoothedGain += (targetGain - activePhrase.smoothedGain) * gainSmooth
                        activePhrase.nominalGain = targetGain
                        beatHit = CrossmixMasterBalance.softBusCompress(raw * activePhrase.smoothedGain)
                    } else {
                        beatHit = activePhrase.player.phraseSample(sampleIdx, activePhrase.pulseCount, activePhrase.pattern, sqrt(activePhrase.power), activePhrase.intensity)
                    }
                    activePhrase.lastFrame = relative
                    activePhrase.framesProcessed++
                    if (activePhrase.isPreview) {
                        previewFramesProcessed++
                        previewNominalGain = activePhrase.nominalGain
                        previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                    }
                }
            }

            var hit = 0f
            if (activeClip != null && !activeClip.complete) {
                val targetRelDb = when {
                    clipIsManual && soloActive -> 5.0f
                    clipIsManual -> 4.0f
                    else -> 3.0f
                }
                val baseIntensity = if (clipIsManual) previewIntensity else openingIntensity
                val targetDropGain = CrossmixMasterBalance.dynamicBusGain(
                    dryRms = localDryRms,
                    sampleActiveRms = activeClip.activeRms,
                    targetRelDb = targetRelDb,
                    trimDb = liveSettings.dropTrimDb,
                    autoBalance = liveSettings.autoBalance,
                    muted = liveSettings.dropMuted,
                ) * baseIntensity.coerceIn(0f, 1.5f)
                val fIdx = if (clipIsManual) previewFrame++ else openingFrame++
                if (fIdx == 0L) smoothedDropGain = targetDropGain
                else smoothedDropGain += (targetDropGain - smoothedDropGain) * gainSmooth
                hit = activeClip.openingSample(fIdx, sampleRate, smoothedDropGain)
                if (clipIsManual) {
                    previewNominalGain = targetDropGain
                    previewFramesProcessed++
                    previewStatus = if (activeClip.complete) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE
                    else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                } else {
                    sessionDropNominalGain = targetDropGain
                    sessionDropFrames++
                    sessionDropStatus = if (activeClip.complete) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERED
                    else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                }
            }

            var fxWetL = 0f
            var fxWetR = 0f
            if (fxPrev != null && !fxPrev.done) {
                val p = (fxPrev.frame.toFloat() / fxPrev.totalFrames.coerceAtLeast(1L)).coerceIn(0f, 1f)
                val preRoll = fxPrev.automatic && (mediaFrame + i < (fxPrev.anchorFrame ?: Double.NEGATIVE_INFINITY))
                val fxDepth = if (preRoll) 0f else liveSettings.effectiveFxDepth
                // Preview the selected technique, not one generic echo mislabeled as every FX.
                // This is a bounded single-deck audition; the full transition uses the style DSP.
                val rate = fxPrev.rate
                val echoDelay = (fxPrev.beatFrames?.div(2) ?: (rate * .28f).toInt()).coerceAtLeast(64)
                val dL = fxPrev.delayed(fxPrev.echoL, echoDelay)
                val dR = fxPrev.delayed(fxPrev.echoR, echoDelay)
                val env = sin(PI * p).toFloat() * fxDepth
                // Raise the high-pass cutoff through the phrase; the wet bus carries the delta from dry.
                val cutoff = .004f + .54f * p * p
                fxPrev.lpL += (dryL - fxPrev.lpL) * cutoff
                fxPrev.lpR += (dryR - fxPrev.lpR) * cutoff
                val reversePeriod = (rate * .32f).toInt().coerceAtLeast(64)
                val reverseDelay = 1 + 2 * (fxPrev.frame % reversePeriod).toInt()
                val tapeDelay = (rate * .90f * p * p).toInt().coerceAtLeast(1)
                val rollPeriod = (fxPrev.beatFrames?.div(if (p < .5f) 2 else if (p < .75f) 4 else 8)
                    ?: (rate * (if (p < .5f) .25f else if (p < .78f) .125f else .0625f)).toInt()).coerceAtLeast(64)
                val rollDelay = rollPeriod + (fxPrev.frame % rollPeriod).toInt()
                var feedback = 0f
                when (fxPrev.style) {
                    CrossmixStyle.Backspin, CrossmixStyle.RewindWash -> {
                        val rL = fxPrev.delayed(fxPrev.echoL, reverseDelay)
                        val rR = fxPrev.delayed(fxPrev.echoR, reverseDelay)
                        val echoMix = if (fxPrev.style == CrossmixStyle.RewindWash) .35f else 0f
                        fxWetL = (rL * .9f + dL * echoMix - if (fxPrev.automatic) dryL else 0f) * env
                        fxWetR = (rR * .9f + dR * echoMix - if (fxPrev.automatic) dryR else 0f) * env
                        feedback = echoMix
                    }
                    CrossmixStyle.TapeStop -> {
                        fxWetL = fxPrev.delayed(fxPrev.echoL, tapeDelay) * env
                        fxWetR = fxPrev.delayed(fxPrev.echoR, tapeDelay) * env
                    }
                    CrossmixStyle.FilterSweep -> {
                        // dry + delta = crossfade(dry, high-pass(dry)); no duplicate boosted dry.
                        fxWetL = -fxPrev.lpL * env
                        fxWetR = -fxPrev.lpR * env
                    }
                    CrossmixStyle.LoopRoll -> {
                        // Slip: read a previously recorded fragment while real media
                        // frames keep advancing. Return to the real playhead on exit.
                        if (!fxPrev.automatic) {
                            fxWetL = dL * .92f * env
                            fxWetR = dR * .92f * env
                            feedback = .48f
                        } else if (!preRoll && fxPrev.historyFrames >= rollPeriod && fxPrev.rollL.size >= rollPeriod) {
                            if (fxPrev.rollSize != rollPeriod) {
                                for (k in 0 until rollPeriod) {
                                    val src = (fxPrev.cursor - rollPeriod + k + fxPrev.echoL.size) % fxPrev.echoL.size
                                    fxPrev.rollL[k] = fxPrev.echoL[src]
                                    fxPrev.rollR[k] = fxPrev.echoR[src]
                                }
                                fxPrev.rollSize = rollPeriod
                                fxPrev.rollOffset = 0
                            }
                            val k = fxPrev.rollOffset
                            // Glide the final 3 ms into the fragment head to avoid clicks.
                            val seam = (rate * .003).toInt().coerceIn(1, rollPeriod / 2)
                            val blend = ((k - rollPeriod + seam).toFloat() / seam).coerceIn(0f, 1f)
                            val head = (k - rollPeriod + seam).coerceAtLeast(0)
                            val wetL = fxPrev.rollL[k] * (1f - blend) + fxPrev.rollL[head] * blend
                            val wetR = fxPrev.rollR[k] * (1f - blend) + fxPrev.rollR[head] * blend
                            fxWetL = (wetL - dryL) * env
                            fxWetR = (wetR - dryR) * env
                            fxPrev.rollOffset = (k + 1) % rollPeriod
                        }
                    }
                    CrossmixStyle.DrumRollRelease -> {
                        val gate = if ((fxPrev.frame % rollPeriod) < rollPeriod * .48) 1f else .12f
                        fxWetL = fxPrev.delayed(fxPrev.echoL, rollDelay) * gate * env
                        fxWetR = fxPrev.delayed(fxPrev.echoR, rollDelay) * gate * env
                    }
                    CrossmixStyle.ReverbWash -> {
                        fxWetL = (dL * .40f + fxPrev.delayed(fxPrev.echoL, (rate * .11f).toInt()) * .30f + fxPrev.delayed(fxPrev.echoL, (rate * .37f).toInt()) * .45f) * env
                        fxWetR = (dR * .40f + fxPrev.delayed(fxPrev.echoR, (rate * .13f).toInt()) * .30f + fxPrev.delayed(fxPrev.echoR, (rate * .41f).toInt()) * .45f) * env
                        feedback = .36f
                    }
                    else -> {
                        fxWetL = dL * .92f * env
                        fxWetR = dR * .92f * env
                        feedback = .48f
                    }
                }
                fxPrev.echoL[fxPrev.cursor] = dryL + dL * feedback * fxDepth
                fxPrev.echoR[fxPrev.cursor] = dryR + dR * feedback * fxDepth
                fxPrev.cursor = (fxPrev.cursor + 1) % fxPrev.echoL.size
                fxPrev.historyFrames++
                if (!preRoll) fxPrev.frame++
                if (!fxPrev.automatic) {
                    previewFramesProcessed++
                    previewNominalGain = fxDepth
                    if (max(abs(fxWetL), abs(fxWetR)) > 0.002f) fxPrev.rendered = true
                }
                if (fxPrev.frame >= fxPrev.totalFrames) {
                    fxPrev.done = true
                    if (!fxPrev.automatic) previewStatus = if (fxPrev.rendered) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE
                    else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERED
                } else if (!fxPrev.automatic) {
                    previewStatus = com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                }
            }

            // Smooth dry ducking: -14 dB in SOLO preview, brief -4 dB musical sidechain during loud drop impacts.
            val dryDuckTarget = when {
                soloActive -> 0.20f
                abs(hit) > 0.04f && (clipIsManual || !liveSettings.dropMuted) -> 0.65f
                else -> 1f
            }
            val duckStep = if (dryDuckTarget < smoothedDryDuck) duckAttack else duckRelease
            smoothedDryDuck += (dryDuckTarget - smoothedDryDuck) * duckStep

            val meterGain = outputGain
            val needsDryLimit = dynamicSessionMixer &&
                maxOf(abs(dryL), abs(dryR)) * meterGain.coerceAtLeast(1f) > CrossmixMasterBalance.MasterKnee
            if ((beatHit == 0f && hit == 0f && fxWetL == 0f && fxWetR == 0f &&
                    smoothedDryDuck > 0.999f && !needsDryLimit) || meterGain == 0f) {
                if (activePhrase != null || activeClip != null || fxPrev != null) {
                    repeat(channels) { ch ->
                        val dry = if (ch == 0) dryL else dryR
                        meters.dry.observe(dry * meterGain); meters.beat.observe(0f)
                        meters.drop.observe(0f); meters.master.observe(dry * meterGain)
                        if (autoPhrase != null && !autoPhrase.done) {
                            beatBusMeters.dry.observe(dry * meterGain); beatBusMeters.beat.observe(0f)
                        }
                    }
                }
                offset += channels * 2
                continue
            }

            repeat(channels) { ch ->
                val rawDry = if (ch == 0) dryL else dryR
                val dryScaled = rawDry * smoothedDryDuck
                val fxWet = if (ch == 0) fxWetL else fxWetR
                val rawSum = dryScaled + beatHit + hit + fxWet
                val mixed = if (dynamicSessionMixer || useDynamicBeat || hit != 0f || fxWet != 0f) {
                    val drive = meterGain.coerceAtLeast(1f)
                    (CrossmixMasterBalance.masterLimit(rawSum * drive) / drive).coerceIn(-1f, 32767f / 32768f)
                } else {
                    CrossmixMasterBalance.softLimit(rawSum).coerceIn(-1f, 32767f / 32768f)
                }
                val ratio = CrossmixMasterBalance.limiterRatio(rawSum, mixed)
                val limRedDb = if (ratio < 0.999f) -CrossmixMasterBalance.linearToDb(ratio) else 0f
                output.putShort(offset, (mixed * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                val meterScale = ratio * meterGain
                meters.dry.observe(dryScaled * meterScale)
                meters.beat.observe(beatHit * meterScale)
                meters.drop.observe(hit * meterScale)
                meters.wet.observe(fxWet * meterScale)
                meters.master.observe(mixed * meterGain)
                // Independent per-bus meters (never overwritten by another layer!).
                if (activePhrase != null) {
                    val targetBus = if (activePhrase.isPreview) previewBusMeters else beatBusMeters
                    targetBus.dry.observe(rawDry * meterGain)
                    targetBus.beat.observe(beatHit * meterScale)
                    targetBus.master.observe(mixed * meterGain)
                    if (abs(beatHit * meterScale) > .001f) activePhrase.rendered = true
                    activePhrase.effectiveGain = activePhrase.nominalGain * ratio
                    activePhrase.limiterRedDb = max(activePhrase.limiterRedDb, limRedDb)
                    if (activePhrase.isPreview) {
                        previewEffectiveGain = activePhrase.effectiveGain
                        previewLimiterRedDb = max(previewLimiterRedDb, limRedDb)
                    }
                }
                if (hit != 0f && activeClip != null) {
                    val targetBus = if (clipIsManual) previewBusMeters else sessionDropBusMeters
                    targetBus.dry.observe(rawDry * meterGain)
                    targetBus.drop.observe(hit * meterScale)
                    targetBus.master.observe(mixed * meterGain)
                    activeClip.observeOutput(hit * meterScale)
                    if (clipIsManual) {
                        previewEffectiveGain = previewNominalGain * ratio
                        previewLimiterRedDb = max(previewLimiterRedDb, limRedDb)
                    } else {
                        sessionDropEffectiveGain = sessionDropNominalGain * ratio
                        sessionDropLimiterRedDb = max(sessionDropLimiterRedDb, limRedDb)
                        if (activeClip.outputPeak > .001f) lastOpeningToken = activeClip.token
                    }
                }
                if (fxPrev != null) {
                    if (fxPrev.automatic) {
                        if (abs(fxWet * meterScale) > .001f) {
                            fxPrev.rendered = true
                            audibleIdleFxToken = fxPrev.token
                        }
                    } else {
                        previewBusMeters.dry.observe(rawDry * meterGain)
                        previewBusMeters.wet.observe(fxWet * meterScale)
                        previewBusMeters.master.observe(mixed * meterGain)
                        previewEffectiveGain = previewNominalGain * ratio
                        previewLimiterRedDb = max(previewLimiterRedDb, limRedDb)
                    }
                }
                offset += 2
            }
        }
        if (dynamicSessionMixer) limitIdleOutput(output, offset, frames * channels * 2)
    }

    private fun limitIdleOutput(output: ByteBuffer, from: Int, end: Int) {
        val drive = outputGain.coerceAtLeast(1f)
        val knee = CrossmixMasterBalance.MasterKnee * 32768f / drive
        var offset = from
        while (offset < end) {
            val sample = output.getShort(offset)
            if (abs(sample.toInt()) > knee) {
                val limited = CrossmixMasterBalance.masterLimit(sample * drive / 32768f) / drive
                output.putShort(offset, (limited * 32768f).roundToInt().toShort())
            }
            offset += 2
        }
    }

    private fun mixSessionBase(output: ByteBuffer, frames: Int, mediaMs: Double?, transitioning: Boolean) {
        val base = sessionBase ?: return
        synchronized(base) {
            if (base.owner !== this || !base.audible || sampleRate <= 0) return
            base.beginBlock(mediaMs, sampleRate)
            val liveSettings = mixerSettings
            val drive = outputGain.coerceAtLeast(1f)
            val rmsStep = 1f / (.10f * sampleRate)
            val gainStep = 1f / (.025f * sampleRate)
            val preview = base.previewUntil > base.framesRendered && lastPreviewToken == base.previewToken
            val requested = CrossmixMasterBalance.dynamicBusGain(
                sqrt(baseDryPower), base.calibrationRms, if (preview) -5f else -9f,
                liveSettings.beatTrimDb, liveSettings.autoBalance, liveSettings.beatMuted,
            )
            var offset = 0
            for (frame in 0 until frames) {
                val dryLeft = output.getShort(offset) / 32768f
                val dryRight = if (channels == 2) output.getShort(offset + 2) / 32768f else dryLeft
                baseDryPower += ((dryLeft * dryLeft + dryRight * dryRight) * .5f - baseDryPower) * rmsStep
                baseGain += (requested - baseGain) * gainStep
                val raw = base.next(sampleRate) * baseGain
                // During overlap the two dry decks have complementary headroom shares.
                val layer = if (transitioning) CrossmixMasterBalance.masterLimit(raw, .105f, .16f)
                    else CrossmixMasterBalance.softBusCompress(raw)
                for (ch in 0 until channels) {
                    val dry = (if (ch == 0) dryLeft else dryRight) * if (preview && base.previewSolo) .20f else 1f
                    val mixed = dry + layer
                    val limited = if (transitioning && !base.previewSolo) mixed.coerceIn(-.89125f / drive, .89125f / drive)
                        else CrossmixMasterBalance.masterLimit(mixed * drive) / drive
                    output.putShort(offset, (limited * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    val scale = CrossmixMasterBalance.limiterRatio(mixed, limited) * outputGain
                    beatBusMeters.beat.observe(layer * scale)
                    beatBusMeters.dry.observe(dry * scale)
                    if (preview) {
                        previewBusMeters.beat.observe(layer * scale)
                        previewBusMeters.dry.observe(dry * scale)
                        previewBusMeters.master.observe(limited * outputGain)
                    }
                    offset += 2
                }
            }
            if (preview) {
                previewFramesProcessed += frames
                previewStatus = if (base.framesRendered >= base.previewUntil) com.mochyy.mochymusic.crossmix.QoreDjEventStatus.DELIVERED_ESTIMATE
                    else com.mochyy.mochymusic.crossmix.QoreDjEventStatus.RENDERING
                previewNominalGain = requested
                previewEffectiveGain = baseGain
            }
        }
    }

    private var nextArmGeneration = 0
    private var renderedGeneration = 0
    private val script: Script? get() = armedScript?.script
    @Volatile private var pendingTimestampUs = Long.MIN_VALUE
    @Volatile private var streamOffsetUs = 0L
    @Volatile private var targetDelayMs = 0.0
    @Volatile private var finishing = false
    @Volatile private var fadingOut = false
    // the outgoing side, once its part is over, stays silent for good: whatever its clock does next
    @Volatile private var silenced = false

    /** what this side is doing right now, for the service's beat lock and its clean-up */
    @Volatile var currentBeat = Float.NaN
        private set
    @Volatile var currentDelayMs = 0.0
        private set
    @Volatile var idle = true
        private set

    @Volatile private var sampleRate = 0
    private var channels = 0
    private var outputBuffer = EmptyBuffer
    private var buffer = EmptyBuffer
    private var inputEnded = false

    // the track's clock, in frames since its start
    @Volatile private var mediaFrame = 0.0
    @Volatile private var clockValid = false
    internal val nextMediaPositionMs: Long?
        get() {
            val rate = sampleRate
            return if (clockValid && rate > 0) (mediaFrame * 1000.0 / rate).toLong() else null
        }
    private var scriptHeard = false
    private var calibrated = false
    private var clockCorrectionMs = 0.0

    private val params = FxParams()
    // the other side of the same transition, worked out from the same beat, so both can share the headroom without talking
    private val otherParams = FxParams()
    private val dspLock = Any()
    private val dsp = Dsp()

    // start a transition on this side, allocation happens here off the audio thread, preserve keeps the delay line, history and smoothed gain across a live chained hand off so the switch is click free
    fun arm(script: Script, preserveDelayAndHistory: Boolean = false) {
        synchronized(dspLock) {
            if (sampleRate > 0) dsp.ensure(sampleRate)
        }
        finishing = false
        fadingOut = false
        silenced = false
        // this side's beat from its last transition ended well past the end, read before the new clock has run once it marked the song done and silenced it
        currentBeat = Float.NaN
        scriptHeard = false
        calibrated = false
        clockCorrectionMs = 0.0
        targetDelayMs = 0.0
        val gen = ++nextArmGeneration
        cancelAutomaticFx()
        cancelIdleBeat()
        if (script.transport == null && script.mixIt == null && script.performanceMode) cancelOpening()
        armedScript = buildArmedScript(script, gen, preserveDelayAndHistory)
        idle = false
    }

    private fun buildArmedScript(script: Script, gen: Int, preserveDelayAndHistory: Boolean): ArmedScript {
        val live = script.transport == null && script.mixIt == null && script.performanceMode
        val light = script.voicePresent || !script.beatMatched || script.energy < 0.38f
        val accent = if (live && !light) {
            CrossmixPerformanceAccents.prepare(script.role, script.style, sampleRate, script.mediaPerBeatMs)
        } else null
        val beatPlayer = if (live && !script.sessionBaseEnabled && script.beatMatched && script.djIntensity > 0f) {
            CrossmixBeatPlayer.prepare(script.role, script.style, sampleRate, script.mediaPerBeatMs, script.energy, light)
        } else null
        val drop = if (live && script.role == CrossmixRole.Outgoing &&
            script.dropPresetId != null && script.dropGain > 0f && sampleRate in 8000..96000
        ) {
            CrossmixDjDrops.bank.firstOrNull { it.id == script.dropPresetId }?.let { preset ->
                // Land at swap when possible, otherwise allow the whole clip plus an EOS release.
                val startMs = min(script.swapBeat * script.mediaPerBeatMs,
                    (script.lengthBeats - 0.25f) * script.mediaPerBeatMs - preset.durationMs)
                if (startMs < 0 || script.voicePresent && script.dropGain >= 1f) null else RenderDrop(preset, gen.toLong(),
                    (startMs * sampleRate / 1000).roundToInt(), sampleRate).takeUnless { it.complete }
            }
        } else null
        return ArmedScript(script, gen, preserveDelayAndHistory, accent, beatPlayer, drop)
    }

    /** where the beat lock wants this side, in ms of delay */
    fun setBeatLockDelay(delayMs: Double) {
        targetDelayMs = delayMs.coerceIn(0.0, MaxDelayMs - 10.0)
    }

    // the incoming side stepping out of the transition, its effects glide away over about 50 ms then its beat lock delay eases back to nothing before the renderer goes idle so the track never jumps in time
    fun finish() {
        finishing = true
        targetDelayMs = 0.0
    }

    /** the outgoing side going away early (a skip or a seek): fade it to silence quickly */
    fun fadeOutNow() { fadingOut = true }

    fun clear() {
        cancelIdleBeat()
        cancelOpening()
        armedScript?.script?.let { JointLevel.release(it.role) }
        armedScript = null
        finishing = false
        fadingOut = false
        silenced = false
        targetDelayMs = 0.0
        currentBeat = Float.NaN
        releaseIdleBuffers()
    }

    // drops multi-megabyte ring and echo buffers once no transition is armed
    fun releaseIdleBuffers() {
        if (armedScript != null) return
        synchronized(dspLock) {
            if (armedScript == null) dsp.release()
        }
    }

    /** from the sink: the timestamp of the buffer about to be processed */
    fun onInputTimestamp(presentationTimeUs: Long) { pendingTimestampUs = presentationTimeUs }

    fun onStreamOffset(offsetUs: Long) {
        // a correction worked out before the real offset arrived would hold the clock minutes out, and the next song silent with it
        if (offsetUs != streamOffsetUs) clockCorrectionMs = 0.0
        streamOffsetUs = offsetUs
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // anything but 16 bit mono or stereo passes straight by, the processor steps out of the chain and crossmix sees it can't render this track and doesn't try
        val takes = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..2
        format = "${inputAudioFormat.sampleRate} Hz, ${inputAudioFormat.channelCount} ch, encoding ${inputAudioFormat.encoding}"
        // taken up at the next flush: the last song's audio still coming through keeps its own rate and channels until then
        pendingSupported = takes
        pendingRate = if (takes) inputAudioFormat.sampleRate else 0
        pendingChannels = if (takes) inputAudioFormat.channelCount else 0
        return if (takes) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    @Volatile private var supported = true
    @Volatile private var pendingSupported = true
    private var pendingRate = 0
    private var pendingChannels = 0

    /** the format the renderer was last set up for, for the log when it can't be mixed */
    @Volatile var format = "not set up yet"
        private set

    /** the renderer has been set up for this side's track (a paused player can be READY before) */
    val configured: Boolean get() = sampleRate > 0 || !supported

    /** set up for a format it can't mix (5.1, float...): the track plays through untouched */
    val unsupported: Boolean get() = !supported

    /** whether this side can play a transition: its track is a format the renderer handles */
    val canRender: Boolean get() = supported && sampleRate > 0

    override fun isActive(): Boolean = pendingSupported

    fun canBypass(): Boolean = (!dynamicSessionMixer && armedScript == null && sessionBase == null && !openingActive && !idleBeatActive) || sampleRate <= 0

    // keeps the track clock in step without copying audio buffers while no transition is armed
    fun advanceIdleClock(bytes: Int) {
        if (bytes <= 0 || channels <= 0) return
        val timestamp = pendingTimestampUs
        if (timestamp != Long.MIN_VALUE) {
            pendingTimestampUs = Long.MIN_VALUE
            mediaFrame = (timestamp - streamOffsetUs) * sampleRate / 1_000_000.0
            clockValid = mediaFrame > -sampleRate
        }
        mediaFrame += bytes / (channels * 2)
        if (armedScript == null) idle = true
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val output = replaceOutputBuffer(size)
        val frames = size / (channels * 2)

        val timestamp = pendingTimestampUs
        if (timestamp != Long.MIN_VALUE) {
            pendingTimestampUs = Long.MIN_VALUE
            mediaFrame = (timestamp - streamOffsetUs) * sampleRate / 1_000_000.0
            clockValid = mediaFrame > -sampleRate
        }

        val baseMediaMs = if (clockValid && sampleRate > 0) mediaFrame * 1000.0 / sampleRate else null
        val armed = armedScript
        if (armed == null || sampleRate <= 0) {
            output.put(inputBuffer)
            if (openingActive || idleBeatActive) synchronized(dspLock) { mixIdleLayers(output, frames) }
            else if (dynamicSessionMixer) limitIdleOutput(output, 0, frames * channels * 2)
            mixSessionBase(output, frames, baseMediaMs, transitioning = false)
            output.flip()
            mediaFrame += frames
            if (armed == null) idle = true
            return
        }

        synchronized(dspLock) {
            if (!dsp.ready(sampleRate)) {
                output.put(inputBuffer)
                output.flip()
                mediaFrame += frames
                return
            }

            if (armed.generation != renderedGeneration) {
                renderedGeneration = armed.generation
                dsp.resetForNewScript(keepDelayAndHistory = armed.preserveDelayAndHistory)
            }
            val active = armed.script

            if (silenced) {
                JointLevel.release(active.role)
                for (i in 0 until frames * channels) output.putShort(0)
                mixSessionBase(output, frames, baseMediaMs, transitioning = active.sessionBaseEnabled)
                inputBuffer.position(inputBuffer.limit())
                output.flip()
                mediaFrame += frames
                return
            }
            inputBuffer.order(ByteOrder.nativeOrder())
            dsp.render(inputBuffer, output, frames, channels, armed)
            if (active.transport != null && active.role == CrossmixRole.Incoming) mixIdleLayers(output, frames, allowBeat = false)
            mixSessionBase(output, frames, baseMediaMs, transitioning = active.sessionBaseEnabled)
            output.flip()
            if (active.role == CrossmixRole.Outgoing && !currentBeat.isNaN() && currentBeat > active.endBeat &&
                armedScript?.generation == armed.generation
            ) {
                silenced = true
            }
        }
    }

    override fun queueEndOfStream() { inputEnded = true; cancelIdleBeat(); if (openingActive) cancelOpening() }
    override fun getOutput(): ByteBuffer = outputBuffer.also { outputBuffer = EmptyBuffer }
    override fun isEnded(): Boolean = inputEnded && outputBuffer === EmptyBuffer

    @Deprecated("Deprecated in Java")
    override fun flush() {
        cancelAutomaticFx()
        cancelIdleBeat()
        if (openingActive && openingFrame > 0L) cancelOpening()
        supported = pendingSupported
        val previousRate = sampleRate
        sampleRate = pendingRate
        channels = pendingChannels
        synchronized(dspLock) {
            if (script != null && sampleRate > 0) dsp.ensure(sampleRate)
            if (!scriptHeard && sampleRate > 0 && previousRate != sampleRate) {
                armedScript?.let { old ->
                    // Incoming deck is armed before Media3 configures its first PCM format.
                    // Instantiate the beat/accents/drop at the actual sample rate rather than
                    // permanently keeping the null layers made when sampleRate was zero.
                    armedScript = buildArmedScript(old.script, old.generation, old.preserveDelayAndHistory)
                }
            }
            dsp.clearState()
        }
        outputBuffer = EmptyBuffer
        inputEnded = false
        clockValid = false
        // a discontinuity after the transition has been heard ends it for this side, so the track carries on untouched rather than replaying the transition from wherever it landed
        if (scriptHeard) {
            armedScript?.accentCancelled = true
            if (script?.role == CrossmixRole.Incoming) clear() else fadingOut = true
        }
    }

    @Deprecated("Deprecated in Java")
    override fun reset() {
        cancelOpening()
        pendingSupported = true
        pendingRate = 0
        pendingChannels = 0
        flush()
        clear()
        sampleRate = 0
        channels = 0
        synchronized(dspLock) { dsp.release() }
        idle = true
    }

    // sized against the kept buffer: getOutput hands outputBuffer back as empty, so sizing against that made a new direct buffer for every block of audio
    private fun replaceOutputBuffer(size: Int): ByteBuffer {
        if (buffer.capacity() < size) buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        else buffer.clear()
        outputBuffer = buffer
        return buffer
    }

    /** all the DSP state for one side. sized for the sample rate when a transition is armed */
    private inner class Dsp {
        private var rate = 0
        private var historyL = FloatArray(0)
        private var historyR = FloatArray(0)
        private var historyMask = 0
        private var writeHead = 0L

        private var echoL = FloatArray(0)
        private var echoR = FloatArray(0)
        private var echoCursor = 0
        private var echoToneL = 0f
        private var echoToneR = 0f
        private var echoLowL = 0f
        private var echoLowR = 0f

        private val reverb = Reverb()
        private val highPassL = Svf(); private val highPassR = Svf()
        private val lowPassL = Svf(); private val lowPassR = Svf()
        private val bandLowL = Svf(); private val bandLowR = Svf()
        private val bandHighL = Svf(); private val bandHighR = Svf()
        // two stages make the bass cut a steep 24 db per octave, so the kick the swap hands away is really gone
        private val bassCutL1 = Svf(); private val bassCutL2 = Svf()
        private val bassCutR1 = Svf(); private val bassCutR2 = Svf()
        private var bassCutOn = false
        // how far the cut is in the signal path, faded over 30 ms both ways: dropping a filter out in one step clicks in the bass
        private var bassCutMix = 0f
        private val noiseFilter = Svf()

        private var flangerL = FloatArray(0)
        private var flangerR = FloatArray(0)
        private var flangerCursor = 0
        private var flangerPhase = 0.0

        private var crushHoldL = 0f
        private var crushHoldR = 0f
        private var crushCounter = 0f
        private var noiseSeed = 0x2545F491
        private var gateLevel = 1f

        // the deck: where in the recording we're reading
        private var deckMode = FxParams.Deck.Live
        private var readHead = 0.0
        private var deckSpeed = 1.0
        private var loopStart = 0.0
        private var loopFrames = 0.0
        private var loopMarkBeat = Float.NaN
        private var scratchAnchor = 0.0
        private var scratchPhase = 0f
        private var scratchPattern = 0
        private var scratchWindowFrames = 0.0
        private var deckFade = 1f

        private var delayFrames = 0.0
        private var finishMix = 0f
        private var outFade = 1f
        // the joint limiter: this side's recent peak before it, and how far it's turned down
        private var musicPower = 0f
        private var peak = 0f
        private var duck = 1f

        // smoothed parameters (current value glides toward the block target)
        private var gain = 0f
        private var lowBand = 1f; private var midBand = 1f; private var highBand = 1f
        private var vocalCenterCut = 0f; private var sideCut = 0f
        private var echoSend = 0f; private var reverbSend = 0f
        private var flangerMix = 0f
        private var crush = 0f
        private var panAngle = 0f
        private var width = 1f
        private var noiseLevel = 0f
        private var started = false

        fun ready(sampleRate: Int) = rate == sampleRate && historyL.isNotEmpty()

        fun ensure(sampleRate: Int) {
            if (rate == sampleRate && historyL.isNotEmpty()) return
            rate = sampleRate
            val historyFrames = Integer.highestOneBit(sampleRate * HistorySeconds) * 2
            historyL = FloatArray(historyFrames); historyR = FloatArray(historyFrames)
            historyMask = historyFrames - 1
            val echoFrames = (sampleRate * MaxEchoSeconds).toInt()
            echoL = FloatArray(echoFrames); echoR = FloatArray(echoFrames)
            val flangerFrames = (sampleRate * 0.02f).toInt() + 4
            flangerL = FloatArray(flangerFrames); flangerR = FloatArray(flangerFrames)
            reverb.setup(sampleRate)
            clearState()
        }

        fun release() {
            rate = 0
            historyL = FloatArray(0); historyR = FloatArray(0)
            echoL = FloatArray(0); echoR = FloatArray(0)
            flangerL = FloatArray(0); flangerR = FloatArray(0)
            reverb.release()
        }

        fun clearState() {
            historyL.fill(0f); historyR.fill(0f)
            writeHead = 0L
            echoL.fill(0f); echoR.fill(0f)
            echoCursor = 0
            echoToneL = 0f; echoToneR = 0f; echoLowL = 0f; echoLowR = 0f
            reverb.clear()
            for (f in arrayOf(highPassL, highPassR, lowPassL, lowPassR, bandLowL, bandLowR, bandHighL, bandHighR, noiseFilter)) f.clear()
            for (f in arrayOf(bassCutL1, bassCutL2, bassCutR1, bassCutR2)) f.clear()
            bassCutOn = false
            bassCutMix = 0f
            flangerL.fill(0f); flangerR.fill(0f)
            flangerCursor = 0
            deckMode = FxParams.Deck.Live
            loopMarkBeat = Float.NaN
            deckFade = 1f
            delayFrames = 0.0
            finishMix = 0f
            outFade = 1f
            musicPower = 0f
            peak = 0f
            duck = 1f
            started = false
            gateLevel = 1f
        }

        fun resetForNewScript(keepDelayAndHistory: Boolean) {
            echoL.fill(0f); echoR.fill(0f)
            echoCursor = 0
            echoToneL = 0f; echoToneR = 0f; echoLowL = 0f; echoLowR = 0f
            reverb.clear()
            for (f in arrayOf(highPassL, highPassR, lowPassL, lowPassR, bandLowL, bandLowR, bandHighL, bandHighR, noiseFilter)) f.clear()
            for (f in arrayOf(bassCutL1, bassCutL2, bassCutR1, bassCutR2)) f.clear()
            bassCutOn = false
            bassCutMix = 0f
            flangerL.fill(0f); flangerR.fill(0f)
            flangerCursor = 0
            deckMode = FxParams.Deck.Live
            loopMarkBeat = Float.NaN
            deckFade = 1f
            finishMix = 0f
            outFade = 1f
            gateLevel = 1f
            crushCounter = 0f
            if (!keepDelayAndHistory) {
                historyL.fill(0f); historyR.fill(0f)
                writeHead = 0L
                delayFrames = 0.0
                peak = 0f
                duck = 1f
                started = false
            } else if (started) {
                // Keep gain/delay/history intact for a click-free live hand-off; clear effect sends back to dry.
                lowBand = 1f; midBand = 1f; highBand = 1f
                vocalCenterCut = 0f; sideCut = 0f
                echoSend = 0f; reverbSend = 0f
                flangerMix = 0f; crush = 0f; panAngle = 0f; width = 1f; noiseLevel = 0f
            }
        }

        fun render(input: ByteBuffer, output: ByteBuffer, frames: Int, channelCount: Int, armed: ArmedScript) {
            val s = armed.script
            val generation = armed.generation
            val sr = rate.toDouble()
            var processed = 0
            while (processed < frames) {
                val block = min(BlockFrames, frames - processed)
                if (clockValid && !calibrated) calibrate(s, sr)
                val beat = if (clockValid) {
                    val heardFrame = if (s.role == CrossmixRole.Outgoing && delayFrames > 0.0) mediaFrame - delayFrames else mediaFrame
                    ((heardFrame * 1_000.0 / sr + clockCorrectionMs - s.anchorMs) / s.mediaPerBeatMs).toFloat()
                } else {
                    Float.NaN
                }
                // an unknown clock (never seen in practice) leaves the incoming side audible, never silent
                if (beat.isNaN()) {
                    params.reset()
                    if (s.role == CrossmixRole.Outgoing) params.gain = 1f
                } else {
                    val move = s.transport
                    val custom = s.mixIt
                    if (move != null) {
                        move.evaluate(s.role, beat / s.lengthBeats, s.transportLengthMs, params)
                    } else if (custom != null) {
                        MixItScriptEvaluator.evaluate(custom, s.role, beat, s.lengthBeats, s.swapBeat, params)
                        val other = if (s.role == CrossmixRole.Outgoing) CrossmixRole.Incoming else CrossmixRole.Outgoing
                        MixItScriptEvaluator.evaluate(custom, other, beat, s.lengthBeats, s.swapBeat, otherParams)
                        params.gain *= headroom(params.gain, otherParams.gain)
                    } else {
                        s.style.evaluate(s.role, beat, s.lengthBeats, s.swapBeat, s.variation, params)
                        val other = if (s.role == CrossmixRole.Outgoing) CrossmixRole.Incoming else CrossmixRole.Outgoing
                        s.style.evaluate(other, beat, s.lengthBeats, s.swapBeat, s.variation, otherParams)
                        if (s.yieldAmount > 0f) {
                            s.style.yieldVocals(s.role, beat, s.lengthBeats, s.swapBeat, s.yieldAmount, params)
                            s.style.yieldVocals(other, beat, s.lengthBeats, s.swapBeat, s.yieldAmount, otherParams)
                        }
                        if (s.performanceMode && !s.beatMatched) {
                            // Effects decorate a continuous base blend when there is no grid lock.
                            val blend = (beat / s.lengthBeats).coerceIn(0f, 1f)
                            val incoming = sqrt(blend)
                            val outgoing = sqrt(1f - blend)
                            params.gain = if (s.role == CrossmixRole.Outgoing) outgoing else incoming
                            otherParams.gain = if (s.role == CrossmixRole.Outgoing) incoming else outgoing
                        }
                        params.gain *= headroom(params.gain, otherParams.gain)
                    }
                    currentBeat = beat
                    if (beat >= -0.5f) scriptHeard = true
                }
                if (s.performanceMode && s.transport == null && s.mixIt == null) {
                    val depth = mixerSettings.effectiveFxDepth
                    params.gateDepth *= depth
                    params.bassCut *= depth
                    params.lowBand = 1f + (params.lowBand - 1f) * depth
                    params.midBand = 1f + (params.midBand - 1f) * depth
                    params.highBand = 1f + (params.highBand - 1f) * depth
                    params.vocalCenterCut *= depth
                    params.sideCut *= depth
                    params.lowCutHz *= depth
                    params.highCutHz = 20_000f + (params.highCutHz - 20_000f) * depth
                    params.flangerMix *= depth
                    params.crush *= depth
                    params.pan *= depth
                    params.orbit *= depth
                    params.width = 1f + (params.width - 1f) * depth
                    if (depth <= .001f) {
                        params.deck = FxParams.Deck.Live
                        params.deckAmount = 0f
                    }
                }
                if (!started) {
                    // first block: start the glides where the style is, so nothing sweeps in from defaults
                    gain = params.gain; echoSend = params.echoSend; reverbSend = params.reverbSend
                    lowBand = params.lowBand; midBand = params.midBand; highBand = params.highBand
                    vocalCenterCut = params.vocalCenterCut; sideCut = params.sideCut
                    flangerMix = params.flangerMix; crush = params.crush; width = params.width
                    noiseLevel = params.noiseLevel
                    started = true
                }
                renderBlock(input, output, block, channelCount, armed, beat)
                processed += block
                mediaFrame += block
            }
            val delayMs = delayFrames * 1_000.0 / sr
            currentDelayMs = delayMs
            // done only once nothing is left ringing either: dropping out of the renderer cuts any tail
            val done = !currentBeat.isNaN() && currentBeat > s.endBeat && abs(delayMs) < 0.05 && delayTargetIsZero() && tailsQuiet()
            val settledDelay = abs(delayMs) < 0.05
            if (s.role == CrossmixRole.Incoming && ((finishing && finishMix >= 1f && settledDelay) || done)) {
                if (this@CrossmixTransitionAudioProcessor.armedScript?.generation == generation) {
                    this@CrossmixTransitionAudioProcessor.armedScript = null
                    idle = true
                    release()
                }
            }
        }

        private fun delayTargetIsZero() = targetDelayMs <= 0.05

        private fun tailsQuiet() = !reverb.ringing && abs(echoToneL) < 1e-6f && abs(echoToneR) < 1e-6f

        // once per transition the sink's clock should put this buffer within a few seconds of the player, if it doesn't trust the player instead plus the few hundred ms the renderer runs ahead of what's heard
        private fun calibrate(s: Script, sr: Double) {
            calibrated = true
            val elapsed = if (s.calibrationNanos > 0L) (System.nanoTime() - s.calibrationNanos) / 1_000_000.0 else 0.0
            val expected = s.calibrationMs + elapsed
            val clockMs = mediaFrame * 1_000.0 / sr
            clockCorrectionMs = if (abs(clockMs - expected) < 5_000.0) 0.0 else expected + 250.0 - clockMs
        }

        private fun renderBlock(input: ByteBuffer, output: ByteBuffer, block: Int, channelCount: Int, armed: ArmedScript, beat: Float) {
            val s = armed.script
            val performance = s.performanceMode && s.transport == null && s.mixIt == null && beat.isFinite()
            val outgoing = s.role == CrossmixRole.Outgoing
            val accent = if (performance && beat >= 0f && !armed.accentCancelled && armed.accent?.rate == rate) armed.accent else null
            val beatPlayer = if (performance && beat >= 0f && !armed.accentCancelled && armed.beatPlayer?.sampleRate == rate) armed.beatPlayer else null
            val drop = if (performance && !armed.accentCancelled && !fadingOut && !finishing &&
                armed.drop?.rate == rate) armed.drop else null
            val dropFrame = if (drop == null) 0 else
                (beat * s.mediaPerBeatMs * rate / 1000).roundToInt() - drop.startFrame
            val swapFrame = if (accent == null && beatPlayer == null) 0 else ((beat - s.swapBeat) * s.mediaPerBeatMs * rate / 1_000.0).roundToInt()
            // Keep wet returns (echo/reverb) independent of the dry fader; apply only a brief
            // 0.25-beat anti-click release at the very end of the scripted window.
            val tail = if (performance && outgoing) (s.lengthBeats - beat).coerceIn(0f, 1f) else 1f
            val wetEnd = if (s.style.tailBeats > 0) max(s.lengthBeats, s.endBeat - 1f) else s.lengthBeats
            val wetTail = if (performance && outgoing) ((wetEnd - beat) * 4f).coerceIn(0f, 1f) else 1f
            // The two independently queued decks can carry correlated peaks. Divide the
            // instantaneous ceiling smoothly between them, in addition to the joint limiter.
            val share = if (performance) {
                val progress = (beat / s.lengthBeats).coerceIn(0f, 1f)
                // Reserve a modest return budget until the actual wet tail release;
                // complementary caps retain the correlated-peak bound for both decks.
                val tailEnd = s.lengthBeats + s.style.tailBeats
                val outgoingShare = max(1f - progress, .14f * ((tailEnd - beat) * 4f).coerceIn(0f, 1f))
                if (outgoing) outgoingShare else 1f - outgoingShare
            } else 1f
            val sr = rate.toFloat()
            val inv = 1f / block
            val musicalBeatFrames = s.musicalBeatMs * rate / 1_000.0

            // block targets
            val gainT = params.gain
            val lowT = params.lowBand; val midT = params.midBand; val highT = params.highBand
            val vocalCutT = params.vocalCenterCut; val sideCutT = params.sideCut
            val echoT = params.echoSend; val reverbT = params.reverbSend
            val flangerT = params.flangerMix; val crushT = params.crush; val widthT = params.width
            val noiseT = params.noiseLevel
            val orbitAngle = if (params.orbit > 0f && !beat.isNaN()) {
                (params.orbit * sin(2.0 * PI * beat / params.orbitBeats)).toFloat()
            } else 0f
            val panT = (params.pan + orbitAngle).coerceIn(-1f, 1f)

            // a sweep resting at its 20 Hz end is "off": nothing is engaged until it really moves
            val hpOn = params.lowCutHz > 21f
            val lpOn = params.highCutHz < 19_000f
            if (hpOn) { highPassL.set(params.lowCutHz, params.resonance, sr); highPassR.copyCoefficients(highPassL) }
            if (lpOn) { lowPassL.set(params.highCutHz, params.resonance, sr); lowPassR.copyCoefficients(lowPassL) }
            val isolate = lowT != 1f || midT != 1f || highT != 1f ||
                lowBand != 1f || midBand != 1f || highBand != 1f ||
                vocalCutT > 0.001f || vocalCenterCut > 0.001f ||
                sideCutT > 0.001f || sideCut > 0.001f
            if (isolate) {
                bandLowL.set(220f, 0.6f, sr); bandLowR.copyCoefficients(bandLowL)
                bandHighL.set(2_600f, 0.6f, sr); bandHighR.copyCoefficients(bandHighL)
            }
            // the bass cut fades into the path when it's wanted and back out once it's done, never switched in one step
            val bassCutWanted = params.bassCut > 0.001f
            if (bassCutWanted) bassCutOn = true
            val bassCutStep = 1f / (0.03f * sr)
            if (bassCutOn) {
                val hz = BassCutFromHz * (BassCutToHz / BassCutFromHz).pow(params.bassCut.coerceIn(0f, 1f))
                bassCutL1.set(hz, ButterworthQ1, sr); bassCutR1.copyCoefficients(bassCutL1)
                bassCutL2.set(hz, ButterworthQ2, sr); bassCutR2.copyCoefficients(bassCutL2)
            }
            val noiseOn = noiseT > 0f || noiseLevel > 0.0001f
            if (noiseOn) noiseFilter.set(params.noiseHz, 1.6f, sr)

            val echoFrames = (params.echoBeats * musicalBeatFrames).coerceIn(32.0, echoL.size - 2.0).toInt()
            val feedback = params.echoFeedback.coerceIn(0f, 0.92f)
            // fed so the repeats settle at the song's own level whatever the feedback; at full send and 0.72 feedback they used to pile up to over three times as loud
            val echoInput = sqrt(1f - feedback * feedback)
            val rmsStep = 1f - exp(-1f / (0.08f * sr))
            val musicRms = sqrt(musicPower).coerceAtLeast(0.08f)
            val liveMixer = mixerSettings
            val fxScale = if (performance) liveMixer.effectiveFxDepth else 1f
            val liveBeatTrim = if (!performance) 1f else if (liveMixer.beatMuted) 0f else CrossmixMasterBalance.dbToLinear(liveMixer.beatTrimDb)
            val transitionBeatGain = if (dynamicSessionMixer && beatPlayer != null) {
                CrossmixMasterBalance.dynamicBusGain(
                    dryRms = musicRms, sampleActiveRms = beatPlayer.activeHitRms,
                    targetRelDb = if (s.voicePresent) -3f else -1f,
                    trimDb = liveMixer.beatTrimDb, autoBalance = liveMixer.autoBalance,
                    muted = liveMixer.beatMuted,
                ) * s.djIntensity.coerceIn(0f, 1.5f)
            } else 1f
            val dropLevel = if (!performance) {
                s.dropGain.coerceIn(0f, 2f) * s.djIntensity.coerceIn(0f, 1.5f) * (0.48f + musicRms).coerceAtMost(1f)
            } else {
                s.dropGain.coerceIn(0f, 2f) * s.djIntensity.coerceIn(0f, 1.5f) *
                    CrossmixMasterBalance.dynamicBusGain(
                        dryRms = musicRms,
                        sampleActiveRms = armed.drop?.activeRms ?: 0.24f,
                        targetRelDb = 3.0f,
                        trimDb = liveMixer.dropTrimDb,
                        autoBalance = liveMixer.autoBalance,
                        muted = liveMixer.dropMuted,
                    )
            }
            val attack = 1f - exp(-1f / (0.001f * sr))
            val release = 1f - exp(-1f / (0.15f * sr))
            val partner = JointLevel.partnerOf(s.role)
            val toneCoefficient = 0.08f + 0.85f * params.echoTone
            reverb.configure(params.reverbSize, params.reverbFreeze)

            // gate: on for the first part of each step, with 2 ms edges
            val gateOn = params.gateDepth > 0.001f && !beat.isNaN()
            val gateEdge = 1f / (0.002f * sr)
            val stepsPerFrame = params.gateDivision / musicalBeatFrames.toFloat()
            var gatePhase = if (gateOn) frac((beat * s.mediaPerBeatMs / s.musicalBeatMs).toFloat() * params.gateDivision) else 0f

            // the deck
            updateDeck(params, beat, s)
            val targetDelayFrames = targetDelayMs * rate / 1_000.0
            // the beat lock moves the next song like a dj nudging a platter: while it can't be heard yet it jumps straight into place, quiet under the other song it bends up to 2%, out in front it creeps at 0.35%
            val silentStill = s.role == CrossmixRole.Incoming && !beat.isNaN() && beat < 0f && gain < 0.001f && gainT < 0.001f
            if (silentStill) delayFrames = targetDelayFrames
            val maxDelayGlide = 0.0035 + 0.02 * (1f - gain.coerceIn(0f, 1f)).let { it * it * it }  // frames of delay change per frame

            val crushStep = 1f + crushT * 15f
            val crushLevels = 65_536f / (1 shl (crushT * 11f).toInt().coerceIn(0, 11))

            for (i in 0 until block) {
                var l = input.getShort() / 32_768f
                var r = if (channelCount == 2) input.getShort() / 32_768f else l
                val dryL = l; val dryR = r
                if (performance) musicPower += ((l * l + r * r) * 0.5f - musicPower) * rmsStep

                // record what just arrived, then read the deck
                val w = (writeHead and historyMask.toLong()).toInt()
                historyL[w] = l; historyR[w] = r
                writeHead++

                // beat-lock delay glides toward its target, no faster than a nudge
                val delayError = targetDelayFrames - delayFrames
                delayFrames += delayError.coerceIn(-maxDelayGlide, maxDelayGlide)

                when (deckMode) {
                    FxParams.Deck.Live -> {
                        if (delayFrames > 0.01) {
                            val pos = writeHead - 1 - delayFrames
                            l = readHistory(historyL, pos); r = readHistory(historyR, pos)
                        }
                    }
                    FxParams.Deck.Loop -> {
                        val offset = ((readHead - loopStart) % loopFrames).let { if (it < 0) it + loopFrames else it }
                        val pos = loopStart + offset
                        l = readHistory(historyL, pos); r = readHistory(historyR, pos)
                        // a 3 ms crossfade over the loop seam
                        val seam = (0.003 * rate)
                        if (offset > loopFrames - seam) {
                            val t = ((offset - (loopFrames - seam)) / seam).toFloat()
                            val head = if (performance) loopStart + (offset - loopFrames)
                                else loopStart + (offset - (loopFrames - seam))
                            l = l * (1f - t) + readHistory(historyL, head) * t
                            r = r * (1f - t) + readHistory(historyR, head) * t
                        }
                        readHead += 1.0
                    }
                    FxParams.Deck.SpinBack, FxParams.Deck.TapeStop -> {
                        l = readHistory(historyL, readHead); r = readHistory(historyR, readHead)
                        readHead += deckSpeed
                        // never read past what has been recorded, nor further back than kept
                        readHead = readHead.coerceIn((writeHead - historyL.size + 8).toDouble(), (writeHead - 1).toDouble())
                    }
                    FxParams.Deck.Scratch -> {
                        val minRead = (writeHead - historyL.size + 8).toDouble()
                        val maxRead = (writeHead - 1).toDouble()
                        val framePhase = (scratchPhase + i.toFloat() / max(1, block) * 0.015f).coerceIn(0f, 1f)
                        val pos = QoreScratchCursor.readPosition(
                            anchorHead = scratchAnchor,
                            phase01 = framePhase,
                            windowFrames = scratchWindowFrames,
                            pattern = scratchPattern,
                            minRead = minRead,
                            maxRead = maxRead,
                        )
                        val fader = QoreScratchCursor.faderGain(framePhase, scratchPattern)
                        l = readHistory(historyL, pos) * fader
                        r = readHistory(historyR, pos) * fader
                    }
                }
                if (deckFade < 1f) {
                    // switching decks crossfades from the live signal over ~4 ms
                    l = dryL + (l - dryL) * deckFade; r = dryR + (r - dryR) * deckFade
                    deckFade = min(1f, deckFade + 1f / (0.004f * sr))
                }
                // the track as it is before any tone shaping: what finishing glides back to
                val plainL = l; val plainR = r

                gain += (gainT - gain) * inv * 4f
                lowBand += (lowT - lowBand) * inv * 4f; midBand += (midT - midBand) * inv * 4f; highBand += (highT - highBand) * inv * 4f
                vocalCenterCut += (vocalCutT - vocalCenterCut) * inv * 4f; sideCut += (sideCutT - sideCut) * inv * 4f
                echoSend += (echoT - echoSend) * inv * 4f; reverbSend += (reverbT - reverbSend) * inv * 4f
                flangerMix += (flangerT - flangerMix) * inv * 4f; crush += (crushT - crush) * inv * 4f
                width += (widthT - width) * inv * 4f; noiseLevel += (noiseT - noiseLevel) * inv * 4f
                panAngle += (panT - panAngle) * inv * 4f

                // three-band isolator + mid/side vocal & instrument separator
                if (isolate) {
                    val lowL = bandLowL.lowPass(l); val lowR = bandLowR.lowPass(r)
                    val highL = bandHighL.highPass(l); val highR = bandHighR.highPass(r)
                    var midL = l - lowL - highL
                    var midR = r - lowR - highR
                    if (vocalCenterCut > 0.001f || sideCut > 0.001f) {
                        val center = (midL + midR) * 0.5f * (1f - vocalCenterCut * 0.88f)
                        val side = (midL - midR) * 0.5f * (1f - sideCut * 0.82f)
                        midL = center + side
                        midR = center - side
                    }
                    l = lowL * lowBand + midL * midBand + highL * highBand
                    r = lowR * lowBand + midR * midBand + highR * highBand
                }
                if (hpOn) { l = highPassL.highPass(l); r = highPassR.highPass(r) }
                if (lpOn) { l = lowPassL.lowPass(l); r = lowPassR.lowPass(r) }
                if (bassCutOn) {
                    bassCutMix = if (bassCutWanted) min(1f, bassCutMix + bassCutStep) else max(0f, bassCutMix - bassCutStep)
                    val cutL = bassCutL2.highPass(bassCutL1.highPass(l)); val cutR = bassCutR2.highPass(bassCutR1.highPass(r))
                    l += (cutL - l) * bassCutMix; r += (cutR - r) * bassCutMix
                }

                if (flangerMix > 0.001f) {
                    flangerPhase += params.flangerRateHz / sr
                    if (flangerPhase >= 1.0) flangerPhase -= 1.0
                    val delay = (0.0006 + 0.0042 * (0.5 + 0.5 * sin(2 * PI * flangerPhase))) * rate
                    val readPos = flangerCursor - delay
                    val fl = readRing(flangerL, readPos); val fr = readRing(flangerR, readPos + 0.0007 * rate)
                    flangerL[flangerCursor] = l + fl * 0.55f; flangerR[flangerCursor] = r + fr * 0.55f
                    flangerCursor = (flangerCursor + 1) % flangerL.size
                    l += (fl - l) * flangerMix * 0.5f; r += (fr - r) * flangerMix * 0.5f
                }

                if (crush > 0.001f) {
                    crushCounter += 1f
                    if (crushCounter >= crushStep) {
                        crushCounter -= crushStep
                        crushHoldL = (l * crushLevels).roundToInt() / crushLevels
                        crushHoldR = (r * crushLevels).roundToInt() / crushLevels
                    }
                    l += (crushHoldL - l) * crush; r += (crushHoldR - r) * crush
                }

                // the gate chops the track itself, never its echoes
                var gate = 1f
                if (gateOn) {
                    gatePhase += stepsPerFrame
                    if (gatePhase >= 1f) gatePhase -= floor(gatePhase)
                    val open = gatePhase < params.gateDuty
                    val target = if (open) 1f else 1f - params.gateDepth
                    gateLevel += (target - gateLevel).coerceIn(-gateEdge, gateEdge)
                    gate = gateLevel
                }

                val sendL = l; val sendR = r
                val baseL = if (performance && deckMode != FxParams.Deck.Live) dryL else plainL
                val baseR = if (performance && deckMode != FxParams.Deck.Live) dryR else plainR
                if (performance && !s.beatMatched) {
                    // Leave some of the continuous song audible beneath filters and tape gestures.
                    val mix = 0.75f * fxScale
                    l = baseL + (l - baseL) * mix
                    r = baseR + (r - baseR) * mix
                }
                var wetLTotal = 0f
                var wetRTotal = 0f

                // beat-synced echo: dark or bright repeats, optionally bouncing side to side
                if (echoSend > 0.0005f || echoL.isNotEmpty() && abs(echoToneL) > 1e-6f) {
                    val read = (echoCursor - echoFrames + echoL.size) % echoL.size
                    val el = echoL[read]; val er = echoR[read]
                    echoToneL += toneCoefficient * (el - echoToneL); echoToneR += toneCoefficient * (er - echoToneR)
                    echoLowL += 0.004f * (echoToneL - echoLowL); echoLowR += 0.004f * (echoToneR - echoLowR)
                    val wetL = echoToneL - echoLowL; val wetR = echoToneR - echoLowR
                    if (params.echoPingPong) {
                        echoL[echoCursor] = sendR * echoSend * echoInput + wetR * feedback + Denormal
                        echoR[echoCursor] = sendL * echoSend * echoInput + wetL * feedback + Denormal
                    } else {
                        echoL[echoCursor] = sendL * echoSend * echoInput + wetL * feedback + Denormal
                        echoR[echoCursor] = sendR * echoSend * echoInput + wetR * feedback + Denormal
                    }
                    echoCursor = (echoCursor + 1) % echoL.size
                    wetLTotal += wetL; wetRTotal += wetR
                }

                if (reverbSend > 0.0005f || reverb.ringing) {
                    reverb.process(sendL * reverbSend, sendR * reverbSend)
                    wetLTotal += reverb.outL; wetRTotal += reverb.outR
                }

                if (noiseLevel > 0.0001f) {
                    noiseSeed = noiseSeed * 1_664_525 + 1_013_904_223
                    val white = (noiseSeed ushr 9) * (1f / 4_194_304f) - 1f
                    val band = noiseFilter.bandPass(white) * noiseLevel
                    wetLTotal += band; wetRTotal += band
                }

                var percHit = 0f
                var beatHit = 0f
                if (accent != null) {
                    percHit += accent.sample(swapFrame + i) * fxScale
                }
                if (beatPlayer != null) {
                    val hit = if (dynamicSessionMixer) {
                        CrossmixMasterBalance.softBusCompress(beatPlayer.transitionRawSample(swapFrame + i) * transitionBeatGain)
                    } else beatPlayer.sample(swapFrame + i, musicRms) * s.djIntensity.coerceIn(0f, 1.5f) * liveBeatTrim
                    // A vocal-safe atmospheric swoosh is wet FX, not evidence of a beat.
                    if (s.voicePresent || s.energy < 0.38f || s.style == CrossmixStyle.AtmosphericDrop) {
                        wetLTotal += hit; wetRTotal += hit
                    } else { beatHit = hit; percHit += hit }
                }
                if (performance && fxScale < 0.999f) {
                    wetLTotal *= fxScale
                    wetRTotal *= fxScale
                }

                val dropHit = CrossmixMasterBalance.softBusCompress(drop?.sample(dropFrame + i, dropLevel) ?: 0f)
                percHit += dropHit
                var mixL: Float
                var mixR: Float
                if (performance) {
                    mixL = CrossmixMasterBalance.combineLayers(l, wetLTotal, percHit, gain * gate, tail, wetTail)
                    mixR = CrossmixMasterBalance.combineLayers(r, wetRTotal, percHit, gain * gate, tail, wetTail)
                } else {
                    mixL = l * gain * gate + wetLTotal + percHit
                    mixR = r * gain * gate + wetRTotal + percHit
                    if (tail < 1f) {
                        mixL *= tail
                        mixR *= tail
                    }
                }

                // Source-layer components before common width/pan/limiter scaling.
                val dryFactor = if (performance) (gain * gate).coerceIn(0f, 1.25f) * tail else gain * gate
                val dryOutL = baseL * dryFactor; val dryOutR = baseR * dryFactor
                val wetOutL = wetLTotal * wetTail + (percHit - dropHit - beatHit) + (l - baseL) * dryFactor * fxScale
                val wetOutR = wetRTotal * wetTail + (percHit - dropHit - beatHit) + (r - baseR) * dryFactor * fxScale
                var meterDryL = dryOutL; var meterDryR = dryOutR
                var meterWetL = wetOutL; var meterWetR = wetOutR
                var meterBeatL = beatHit; var meterBeatR = beatHit
                var meterDropL = dropHit; var meterDropR = dropHit

                // width, then an equal-power pan
                if (width != 1f) {
                    val mid = (mixL + mixR) * 0.5f
                    val side = (mixL - mixR) * 0.5f * width
                    mixL = mid + side; mixR = mid - side
                    if (performance) {
                        val dryMid = (dryOutL + dryOutR) * .5f
                        val drySide = (dryOutL - dryOutR) * .5f * width
                        meterDryL = dryMid + drySide; meterDryR = dryMid - drySide
                        val wetMid = (wetOutL + wetOutR) * .5f
                        val wetSide = (wetOutL - wetOutR) * .5f * width
                        meterWetL = wetMid + wetSide; meterWetR = wetMid - wetSide
                    }
                }
                if (abs(panAngle) > 0.001f) {
                    val angle = (panAngle + 1f) * (PI.toFloat() / 4f)
                    val gl = cos(angle) * Sqrt2; val gr = sin(angle) * Sqrt2
                    mixL *= gl; mixR *= gr
                    if (performance) {
                        meterDryL *= gl; meterDryR *= gr; meterWetL *= gl; meterWetR *= gr
                        meterBeatL *= gl; meterBeatR *= gr; meterDropL *= gl; meterDropR *= gr
                    }
                }

                var layerGain = 1f
                // leaving the transition: glide back to the plain (still beat-locked) track
                if (finishing && s.role == CrossmixRole.Incoming) {
                    finishMix = min(1f, finishMix + 1f / (0.05f * sr))
                    mixL += (plainL - mixL) * finishMix; mixR += (plainR - mixR) * finishMix
                    if (performance) {
                        meterDryL += (plainL - meterDryL) * finishMix; meterDryR += (plainR - meterDryR) * finishMix
                        meterWetL *= 1f - finishMix; meterWetR *= 1f - finishMix
                        meterBeatL *= 1f - finishMix; meterBeatR *= 1f - finishMix
                        meterDropL *= 1f - finishMix; meterDropR *= 1f - finishMix
                    }
                }
                if (fadingOut) {
                    outFade = max(0f, outFade - 1f / (0.06f * sr))
                    mixL *= outFade; mixR *= outFade
                    layerGain *= outFade
                }

                // the two songs play on two tracks that android adds together after this, so each side keeps the pair under the ceiling, tails included
                val level = max(abs(mixL), abs(mixR))
                if (!level.isNaN()) peak += (level - peak) * (if (level > peak) attack else release)
                val want = if (performance && share > 0f && share < 1f && !finishing && !fadingOut) {
                    CrossmixMasterBalance.coordinatedDuckGain(peak, partner, Ceiling)
                } else {
                    val together = sqrt(peak * peak + partner * partner)
                    if (together > Ceiling) Ceiling / together else 1f
                }
                duck += (want - duck) * (if (want < duck) attack else release)
                mixL *= duck; mixR *= duck
                layerGain *= duck

                if (performance && share < 1f && !finishing && !fadingOut) {
                    val hasTailOrDrop = max(abs(wetLTotal), abs(wetRTotal)) > 0.0005f || abs(dropHit) > 0.0005f
                    val ceiling = if (s.sessionBaseEnabled) CrossmixMasterBalance.MasterCeiling - .16f else CrossmixMasterBalance.MasterCeiling
                    val cap = if (share <= 0f && hasTailOrDrop) 0.12f else ceiling * share
                    if (cap <= 0f) {
                        mixL = 0f
                        mixR = 0f
                        layerGain = 0f
                    } else if (level * duck > Knee * cap) {
                        val scale = limit(level * duck / cap) * cap / (level * duck)
                        mixL *= scale
                        mixR *= scale
                        layerGain *= scale
                    }
                }
                val preLimitL = mixL; val preLimitR = mixR
                if (performance) {
                    val drive = outputGain.coerceAtLeast(1f)
                    val ceiling = if (s.sessionBaseEnabled) CrossmixMasterBalance.MasterCeiling - .16f else CrossmixMasterBalance.MasterCeiling
                    val knee = if (s.sessionBaseEnabled) .64f else CrossmixMasterBalance.MasterKnee
                    mixL = CrossmixMasterBalance.masterLimit(mixL * drive, knee, ceiling) / drive
                    mixR = CrossmixMasterBalance.masterLimit(mixR * drive, knee, ceiling) / drive
                } else {
                    mixL = limit(mixL); mixR = limit(mixR)
                }
                var wet = false
                if (performance) {
                    val meters = armed.meters
                    val scaleL = layerGain * outputGain * CrossmixMasterBalance.limiterRatio(preLimitL, mixL)
                    val scaleR = layerGain * outputGain * CrossmixMasterBalance.limiterRatio(preLimitR, mixR)
                    if (!armed.firstDryOverlapBeat.isFinite() && beat > 0f && beat < s.lengthBeats &&
                        !finishing && !fadingOut &&
                        max(abs(meterDryL * scaleL), abs(meterDryR * scaleR)) > .001f) {
                        armed.firstDryOverlapBeat = beat
                    }
                    meters.dry.observe(meterDryL * scaleL); meters.wet.observe(meterWetL * scaleL)
                    meters.beat.observe(meterBeatL * scaleL); meters.drop.observe(meterDropL * scaleL); meters.master.observe(mixL * outputGain)
                    if (dropHit != 0f) drop?.observeOutput(meterDropL * scaleL)
                    if (channelCount == 2) {
                        meters.dry.observe(meterDryR * scaleR); meters.wet.observe(meterWetR * scaleR)
                        meters.beat.observe(meterBeatR * scaleR); meters.drop.observe(meterDropR * scaleR); meters.master.observe(mixR * outputGain)
                        if (dropHit != 0f) drop?.observeOutput(meterDropR * scaleR)
                    }
                    wet = max(abs(meterWetL * scaleL), abs(meterWetR * scaleR)) > 0.001f
                    if (max(abs(meterBeatL * scaleL), abs(meterBeatR * scaleR)) > .001f) armed.beatRendered = true
                } else wet = max(abs(wetLTotal), abs(wetRTotal)) * wetTail > .001f
                if (wet && !armed.wetRendered && share > 0f) armed.wetRendered = true
                val filtering = bassCutMix > 0.001f || hpOn || lpOn || deckMode != FxParams.Deck.Live
                val hasRealFx = wet || abs(percHit) > 0.001f ||
                    (filtering && max(abs(l - plainL), abs(r - plainR)) * gain * tail > 0.001f)
                if (!armed.rendered && beat > 0f && beat <= s.lengthBeats && !finishing && !fadingOut &&
                    s.transport == null && s.mixIt == null && max(abs(mixL), abs(mixR)) > 0.001f &&
                    (hasRealFx || (!performance && gain < 0.999f))
                ) armed.firstEffectBeat = beat
                if (mixL.isNaN() || mixR.isNaN()) { mixL = 0f; mixR = 0f; clearState() }
                output.putShort((mixL * 32_767f).roundToInt().coerceIn(-32_768, 32_767).toShort())
                if (channelCount == 2) output.putShort((mixR * 32_767f).roundToInt().coerceIn(-32_768, 32_767).toShort())
            }
            JointLevel.publish(s.role, peak)
            // faded all the way out: off, and fresh for the next time it's wanted
            if (bassCutOn && !bassCutWanted && bassCutMix <= 0f) {
                bassCutOn = false
                for (f in arrayOf(bassCutL1, bassCutL2, bassCutR1, bassCutR2)) f.clear()
            }
        }

        /** decks change on beat boundaries; the read head starts where the music is */
        private fun updateDeck(p: FxParams, beat: Float, s: Script) {
            val musicalBeatFrames = s.musicalBeatMs * rate / 1_000.0
            val live = (writeHead - 1).toDouble()
            when (p.deck) {
                FxParams.Deck.Live -> if (deckMode != FxParams.Deck.Live) { deckMode = FxParams.Deck.Live; deckFade = 0f; loopMarkBeat = Float.NaN }
                FxParams.Deck.Loop -> {
                    val length = (p.deckAmount * musicalBeatFrames).coerceIn(64.0, historyL.size / 2.0)
                    if (deckMode != FxParams.Deck.Loop || p.deckMark != loopMarkBeat) {
                        // a new loop: from the start of the beat it's marked on, in what's been recorded
                        val beatsBack = (beat - p.deckMark).coerceAtLeast(0f) * s.mediaPerBeatMs / s.musicalBeatMs
                        loopStart = live - beatsBack * musicalBeatFrames
                        readHead = live
                        loopFrames = length
                        if (deckMode != FxParams.Deck.Loop) deckFade = 0f
                        deckMode = FxParams.Deck.Loop
                        loopMarkBeat = p.deckMark
                    }
                }
                FxParams.Deck.SpinBack -> {
                    if (deckMode != FxParams.Deck.SpinBack) { readHead = live; deckMode = FxParams.Deck.SpinBack; deckFade = 0f }
                    // a hand pulling the record back hard, then letting it coast to a stop
                    val t = p.deckAmount
                    deckSpeed = -(3.2 * (1.0 - t) * (1.0 - t) + 0.02)
                }
                FxParams.Deck.TapeStop -> {
                    if (deckMode != FxParams.Deck.TapeStop) { readHead = live; deckMode = FxParams.Deck.TapeStop; deckFade = 0f }
                    val t = p.deckAmount.toDouble()
                    deckSpeed = max(0.0, 1.0 - t * sqrt(t))
                }
                FxParams.Deck.Scratch -> {
                    if (deckMode != FxParams.Deck.Scratch) {
                        scratchAnchor = live
                        scratchWindowFrames = (0.28 * rate).coerceIn(256.0, historyL.size / 4.0)
                        deckMode = FxParams.Deck.Scratch
                        deckFade = 0f
                    }
                    scratchPhase = p.deckAmount.coerceIn(0f, 1f)
                    scratchPattern = p.deckMark.roundToInt().coerceAtLeast(0)
                }
            }
        }

        private fun readHistory(buffer: FloatArray, position: Double): Float {
            // four-point Hermite: clean even when the read speed swings through zero
            val base = floor(position)
            val f = (position - base).toFloat()
            val i = base.toLong()
            val ym1 = buffer[((i - 1) and historyMask.toLong()).toInt()]
            val y0 = buffer[(i and historyMask.toLong()).toInt()]
            val y1 = buffer[((i + 1) and historyMask.toLong()).toInt()]
            val y2 = buffer[((i + 2) and historyMask.toLong()).toInt()]
            val c1 = 0.5f * (y1 - ym1)
            val c2 = ym1 - 2.5f * y0 + 2f * y1 - 0.5f * y2
            val c3 = 0.5f * (y2 - ym1) + 1.5f * (y0 - y1)
            return ((c3 * f + c2) * f + c1) * f + y0
        }

        private fun readRing(buffer: FloatArray, position: Double): Float {
            var p = position
            while (p < 0) p += buffer.size
            val i = p.toInt() % buffer.size
            val f = (p - floor(p)).toFloat()
            return buffer[i] + (buffer[(i + 1) % buffer.size] - buffer[i]) * f
        }

        private fun frac(x: Float): Float = x - floor(x)

        /** transparent below -1 dBFS, a smooth knee above: summed tails never clip */
        private fun limit(x: Float): Float {
            val a = abs(x)
            if (a <= Knee) return x
            val over = (a - Knee) / (1f - Knee)
            val shaped = Knee + (1f - Knee) * (over / (1f + over))
            return if (x < 0f) -shaped else shaped
        }
    }

    /** a topology-preserving state-variable filter: stays stable while its cutoff sweeps */
    private class Svf {
        private var g = 0f; private var k = 1.414f; private var a1 = 0f; private var a2 = 0f; private var a3 = 0f
        private var ic1 = 0f; private var ic2 = 0f
        private var low = 0f; private var band = 0f; private var high = 0f

        fun set(cutoffHz: Float, q: Float, sampleRate: Float) {
            val fc = cutoffHz.coerceIn(10f, sampleRate * 0.45f)
            g = tan(PI.toFloat() * fc / sampleRate)
            k = 1f / q.coerceIn(0.3f, 8f)
            a1 = 1f / (1f + g * (g + k)); a2 = g * a1; a3 = g * a2
        }

        fun copyCoefficients(other: Svf) { g = other.g; k = other.k; a1 = other.a1; a2 = other.a2; a3 = other.a3 }

        private fun tick(x: Float) {
            val v3 = x - ic2
            val v1 = a1 * ic1 + a2 * v3
            val v2 = ic2 + a2 * ic1 + a3 * v3
            ic1 = 2f * v1 - ic1 + Denormal
            ic2 = 2f * v2 - ic2 + Denormal
            low = v2; band = v1; high = x - k * v1 - v2
        }

        fun lowPass(x: Float): Float { tick(x); return low }
        fun highPass(x: Float): Float { tick(x); return high }
        fun bandPass(x: Float): Float { tick(x); return band * k }
        fun clear() { ic1 = 0f; ic2 = 0f; low = 0f; band = 0f; high = 0f }
    }

    /** Freeverb, scaled to the sample rate: eight combs and four allpasses a side */
    private class Reverb {
        private val combTuning = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        private val allpassTuning = intArrayOf(556, 441, 341, 225)
        private val spread = 23
        private var combsL = arrayOf<FloatArray>(); private var combsR = arrayOf<FloatArray>()
        private var combIndex = IntArray(8); private var combIndexR = IntArray(8)
        private val filterStoreL = FloatArray(8); private val filterStoreR = FloatArray(8)
        private var allL = arrayOf<FloatArray>(); private var allR = arrayOf<FloatArray>()
        private var allIndex = IntArray(4); private var allIndexR = IntArray(4)
        private var feedback = 0.84f
        private var damp = 0.25f
        var outL = 0f; private set
        var outR = 0f; private set
        private var energy = 0f
        val ringing: Boolean get() = energy > 1e-6f

        fun setup(sampleRate: Int) {
            val scale = sampleRate / 44_100f
            combsL = Array(8) { FloatArray((combTuning[it] * scale).toInt()) }
            combsR = Array(8) { FloatArray(((combTuning[it] + spread) * scale).toInt()) }
            allL = Array(4) { FloatArray((allpassTuning[it] * scale).toInt()) }
            allR = Array(4) { FloatArray(((allpassTuning[it] + spread) * scale).toInt()) }
            clear()
        }

        fun release() { combsL = arrayOf(); combsR = arrayOf(); allL = arrayOf(); allR = arrayOf() }

        fun clear() {
            combsL.forEach { it.fill(0f) }; combsR.forEach { it.fill(0f) }
            allL.forEach { it.fill(0f) }; allR.forEach { it.fill(0f) }
            filterStoreL.fill(0f); filterStoreR.fill(0f)
            combIndex.fill(0); combIndexR.fill(0); allIndex.fill(0); allIndexR.fill(0)
            outL = 0f; outR = 0f; energy = 0f
        }

        fun configure(size: Float, freeze: Float) {
            feedback = (0.7f + 0.28f * size.coerceIn(0f, 1f)) * (1f - freeze) + 0.995f * freeze
            damp = 0.3f * (1f - freeze)
        }

        fun process(inL: Float, inR: Float) {
            if (combsL.isEmpty()) return
            val input = (inL + inR) * 0.015f
            var l = 0f; var r = 0f
            for (c in 0 until 8) {
                l += comb(combsL[c], combIndex, c, filterStoreL, input)
                r += comb(combsR[c], combIndexR, c, filterStoreR, input)
            }
            for (a in 0 until 4) {
                l = allpass(allL[a], allIndex, a, l)
                r = allpass(allR[a], allIndexR, a, r)
            }
            outL = l * 2.6f; outR = r * 2.6f
            energy = energy * 0.999f + (abs(outL) + abs(outR)) * 0.001f
        }

        private fun comb(buffer: FloatArray, index: IntArray, n: Int, store: FloatArray, input: Float): Float {
            val i = index[n]
            val output = buffer[i]
            store[n] = output * (1f - damp) + store[n] * damp + Denormal
            buffer[i] = input + store[n] * feedback
            index[n] = if (i + 1 >= buffer.size) 0 else i + 1
            return output
        }

        private fun allpass(buffer: FloatArray, index: IntArray, n: Int, input: Float): Float {
            val i = index[n]
            val buffered = buffer[i]
            val output = -input + buffered
            buffer[i] = input + buffered * 0.5f + Denormal
            index[n] = if (i + 1 >= buffer.size) 0 else i + 1
            return output
        }
    }

    private companion object {
        val EmptyBuffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
        const val BlockFrames = 32
        const val HistorySeconds = 8
        const val MaxEchoSeconds = 2.5f
        const val MaxDelayMs = 450.0
        const val Knee = 0.89f
        // where the joint limiter holds the two songs together, a little under the soft knee
        const val Ceiling = 0.85f
        // the bass cut rides from out of the way (20 hz) to where the kick and bass line end (200 hz)
        const val BassCutFromHz = 20f
        const val BassCutToHz = 200f
        // the two quality factors of a fourth-order butterworth
        const val ButterworthQ1 = 0.5412f
        const val ButterworthQ2 = 1.3066f
        const val Denormal = 1e-20f
        val Sqrt2 = sqrt(2f)
    }
}

/** each side's recent peak, shared between the two players of a transition so their sum stays under the ceiling; a side that hasn't spoken for a moment counts as quiet */
private object JointLevel {
    private const val StaleNanos = 300_000_000L

    @Volatile private var outgoing = 0f
    @Volatile private var outgoingAt = 0L
    @Volatile private var incoming = 0f
    @Volatile private var incomingAt = 0L

    fun publish(role: CrossmixRole, peak: Float) {
        val now = System.nanoTime()
        if (role == CrossmixRole.Outgoing) {
            outgoing = peak
            outgoingAt = now
        } else {
            incoming = peak
            incomingAt = now
        }
    }

    fun release(role: CrossmixRole) = publish(role, 0f)

    fun partnerOf(role: CrossmixRole): Float {
        val now = System.nanoTime()
        return if (role == CrossmixRole.Outgoing) {
            if (now - incomingAt < StaleNanos) incoming else 0f
        } else {
            if (now - outgoingAt < StaleNanos) outgoing else 0f
        }
    }
}

/** Convert the source musical beat into PCM frames exactly once. */
internal fun sourceBeatFrames(periodMs: Double, sampleRate: Int): Int =
    (periodMs * sampleRate / 1000.0).roundToInt()
