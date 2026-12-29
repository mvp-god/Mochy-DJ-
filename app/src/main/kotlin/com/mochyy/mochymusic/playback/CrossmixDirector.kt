package com.mochyy.mochymusic.playback

import androidx.media3.common.C
import com.mochyy.mochymusic.crossmix.CrossmixDjBrain
import com.mochyy.mochymusic.crossmix.DjSessionPhase
import com.mochyy.mochymusic.crossmix.DjTransitionPlan
import com.mochyy.mochymusic.crossmix.MergeFxFamily
import com.mochyy.mochymusic.crossmix.NativeAnalysisPolicy
import com.mochyy.mochymusic.playback.audio.CrossmixDjDrops
import com.mochyy.mochymusic.playback.audio.QoreSessionBase
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.mochyy.mochymusic.crossmix.CrossmixAnalysisRepository
import com.mochyy.mochymusic.crossmix.CrossmixPerformanceRotation
import com.mochyy.mochymusic.crossmix.CrossmixProfile
import com.mochyy.mochymusic.crossmix.CrossmixPlan
import com.mochyy.mochymusic.crossmix.CrossmixPlanner
import com.mochyy.mochymusic.crossmix.CrossmixRole
import com.mochyy.mochymusic.crossmix.CrossmixSettings
import com.mochyy.mochymusic.crossmix.CrossmixStyle
import com.mochyy.mochymusic.crossmix.CrossmixTrackInput
import com.mochyy.mochymusic.crossmix.TrackAnalysis
import com.mochyy.mochymusic.db.entities.PlaylistTransition
import com.mochyy.mochymusic.mixit.MixItLimits
import com.mochyy.mochymusic.mixit.MixItPlanner
import com.mochyy.mochymusic.playback.audio.CrossmixTransitionAudioProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import com.mochyy.mochymusic.ui.component.DjQoreMonitorSnapshot
import com.mochyy.mochymusic.ui.component.DjQorePair
import com.mochyy.mochymusic.ui.component.QoreDjLayerCounts

// runs crossmix transitions by analysing both songs, planning the hand over and playing it on two players, and if the next song isn't ready in time the sogn just ends as it always did
@UnstableApi
class CrossmixDirector(
    private val scope: CoroutineScope,
    private val host: Host,
    private val analyses: CrossmixAnalysisRepository,
) {
    interface Host {
        val currentPlayer: ExoPlayer
        fun processorFor(player: Player): CrossmixTransitionAudioProcessor?
        /** a new player holding the queue, at [index] / [positionMs], paused, at [parameters], not yet prepared */
        fun createIncoming(index: Int, positionMs: Long, parameters: PlaybackParameters): ExoPlayer
        fun createPerformanceIncoming(index: Int, positionMs: Long, parameters: PlaybackParameters): ExoPlayer =
            createIncoming(index, positionMs, parameters)
        /** [incoming] becomes the session's player; [outgoing] plays on as the fading side */
        fun promote(incoming: ExoPlayer, outgoing: ExoPlayer)
        /** the outgoing side has finished: let its player go */
        fun release(outgoing: ExoPlayer)
        /** a prepared next player that won't be used after all */
        fun discard(incoming: ExoPlayer)
        /** why Crossmix can't run right now (it's off, casting, a song-end sleep timer...), or null */
        fun crossmixBlocker(hasCustomTransition: Boolean = false): String?
        /** user-crafted Mix It transition for this pair in the active playlist, or null if unconfigured */
        fun customTransition(outMediaId: String, inMediaId: String): PlaylistTransition? = null
        fun preparationLeadMs(hasCustomTransition: Boolean): Double = ArmLeadMs
        fun nextIndex(): Int
        /** Confirmed B is safe to read and any shared-cache prefix read has released the source. */
        fun nextRhythmAllowed(item: MediaItem): Boolean = true
        fun nextRhythmBlock(item: MediaItem): String? = null
        /** the song after [index] in the current play order, for pre-warming chained custom transitions */
        fun nextIndexAfter(index: Int): Int = C.INDEX_UNSET
        /** the song's lyrics, fetched if they haven't been yet; synced ones say where its voice is */
        suspend fun lyrics(item: MediaItem): String?
        /** the listener's own speed and pitch, which the transition returns to */
        fun baseParameters(): PlaybackParameters
        /** two songs are playing together (true) or the outgoing one has gone (false) */
        fun onPerformancePlan() = Unit
        fun onPerformanceStart(incoming: ExoPlayer) = Unit
        fun onPerformanceHandoff(incoming: ExoPlayer) = Unit
        // Voice timing only: normal CrossMix can promote tracks at a nonzero cue point.
        fun onLyraHandoffStart(incoming: ExoPlayer) = Unit
        fun onLyraHandoffRelease(incoming: ExoPlayer) = Unit
        fun onMixingChanged(mixing: Boolean)
        /** what Crossmix is doing now, in a line, for the settings screen */
        fun speechBusy(): Boolean = false
        fun speechAudible(): Boolean = speechBusy()
        fun onStatus(status: String)
        /** A non-custom mix could not arm; let the existing crossfade handle the same pair. */
        fun onAutomaticMixUnavailable(outgoing: ExoPlayer, nextIndex: Int) = Unit
        /** the album of the song at [index], for telling continuous albums apart */
        fun albumOf(index: Int): String?
        /** the listener's choices: overlap length, tempo matching, a style of their own, stunts */
        fun settings(): CrossmixSettings
        /** how long play() takes to be heard on this phone, remembered between launches (null until the first mix taught it) */
        fun learnedStartLatencyMs(): Double?
        fun onStartLatencyLearned(ms: Double)
    }

    private val rotation = CrossmixPerformanceRotation()
    var plannedSegmentStartMs: Long? = null
        private set
    private var planningJob: Job? = null
    private var lookaheadAnalysisJob: Job? = null
    private var planningKey: String? = null
    private val planningLedger = com.mochyy.mochymusic.crossmix.CrossmixPlanningLedger()
    private var plannedFirstMoveMs: Long? = null
    private var lastUnresolvedReason: String? = null
    private var fmPlannedBoundary: Pair<ExoPlayer, Long>? = null
    internal fun fmBoundaryFor(player: ExoPlayer): Long? = fmPlannedBoundary?.takeIf { it.first === player }?.second
    internal fun recordFallbackOutcome(performed: Boolean, reasonCode: String?) {
        planningLedger.fallbackResult(performed, reasonCode)
    }
    private fun handoffToFallback(outgoing: ExoPlayer, nextIndex: Int, reasonCode: String) {
        if (live) {
            planningLedger.fallback(reasonCode)
            brain.transitionTo(DjSessionPhase.RECOVER, reasonCode)
        }
        host.onAutomaticMixUnavailable(outgoing, nextIndex)
    }
    private var armed: ExoPlayer? = null
    private var running: Running? = null
    private val retiringJobs = HashSet<Job>()
    private val retiringPlayers = HashSet<ExoPlayer>()
    // listener's true base speed/pitch, preserved across chained transitions (T1 -> T2 -> ...)
    private var userBaseParameters: PlaybackParameters? = null
    private val brain = CrossmixDjBrain()
    internal var taste = com.mochyy.mochymusic.crossmix.CrossmixDjTaste()
    internal fun lastHeard() = brain.monitorState().lastHeardFamily
    private var live = false
    private var sessionId = 0L
    private var epoch = 0L
    private var sinceDrop = 0
    private var dropIndex = 0
    private var immediate = false
    private var lastBeat = Int.MIN_VALUE
    private var lastEvidence = ""
    var intensity = 1f
    private var mixerSettings = com.mochyy.mochymusic.crossmix.QoreDjMixerSettings.Default
    private var openingDone = false
    private var lastOpeningPresetId: String? = null
    private var lastAudibleAccentToken: Long? = null
    private val recentDropIds = ArrayDeque<String>()
    private fun rememberDrop(id: String) {
        recentDropIds.remove(id)
        recentDropIds.addLast(id)
        while (recentDropIds.size > CrossmixDjDrops.bank.size) recentDropIds.removeFirst()
    }
    private var clipToken = 0L
    private var lastSessionAccentAt = 0L
    private var beatWaitReason: String? = null
    private var dropWaitReason: String? = null
    private var sessionBase: QoreSessionBase? = null
    private var baseLoad: Job? = null
    private var basePrepare: Job? = null
    private var baseDeck: ExoPlayer? = null
    private var baseItem: MediaItem? = null
    private var basePeriodMs = Double.NaN
    private var basePreparedLoop: QoreSessionBase.Loop? = null
    private var plannedPair: DjQorePair? = null
    private var lastPair: DjQorePair? = null
    private var layerDeck: ExoPlayer? = null
    private var layerMedia: MediaItem? = null
    private var layerIndex = C.INDEX_UNSET
    private var idleInterventionUsed = false
    private var pendingIdleFx: Pair<Long, CrossmixStyle>? = null
    val ownsTempo get() = speedRamp != null || running != null || armed != null

    /** Live 3-bus mixer propagation without re-arming, flushing, or interrupting active events. */
    fun updateMixerSettings(settings: com.mochyy.mochymusic.crossmix.QoreDjMixerSettings) {
        val clean = settings.sanitized()
        mixerSettings = clean
        host.processorFor(host.currentPlayer)?.mixerSettings = clean
        armed?.let(host::processorFor)?.mixerSettings = clean
        running?.let {
            it.outProcessor.mixerSettings = clean
            it.inProcessor.mixerSettings = clean
        }
    }

    /** Tempo changes are transport policy, unlike ordinary live bus trim changes.
     * Replan an unstarted pair and clamp BOTH active/retiring decks immediately.
     */
    fun onTempoModeChanged() {
        if (!live) return
        val base = PlaybackParameters(QoreSessionTempo.Base, 1f)
        val session = running
        cancelPending(clearCurrentProcessor = session == null)
        userBaseParameters = base
        if (session != null && session.djOwned) {
            session.base = base
            session.tempoModeChanged = true // the previous pair's planned tempo no longer applies
            session.incoming.playbackParameters = base
            session.lastSetSpeed = base.speed
            if (!session.released) {
                session.outgoing.playbackParameters = base
                session.lastSetOutSpeed = base.speed
            }
        }
        retiringPlayers.forEach { it.playbackParameters = base }
        host.currentPlayer.playbackParameters = base
        if (session == null) schedule()
    }

    fun suspendLiveLayers() {
        if (!live) return
        sessionBase?.audible = false
        if (running != null) return
        beatWaitReason = "playback_suspended"
        dropWaitReason = "playback_suspended"
        host.processorFor(host.currentPlayer)?.let {
            if (it.openingRenderedFor(sessionId)) openingDone = true
            it.cancelIdleBeat()
            it.cancelOpening()
            it.cancelAutomaticFx()
        }
    }

    fun preview(
        id: String,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean {
        val deck = host.currentPlayer
        val fx = host.processorFor(deck) ?: return false
        fx.mixerSettings = mixerSettings
        return live && deck.isPlaying && deck.volume > 0f && !isArmingOrRunning && !host.speechAudible() &&
            fx.schedulePreview(++clipToken, id, intensity, mode)
    }

    fun previewBeat(
        pattern: String,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean {
        val deck = host.currentPlayer
        val fx = host.processorFor(deck) ?: return false
        fx.mixerSettings = mixerSettings
        return live && deck.isPlaying && deck.volume > 0f && !isArmingOrRunning && !host.speechAudible() &&
            fx.previewSessionBase(++clipToken, mode)
    }

    fun previewFx(
        style: CrossmixStyle,
        mode: com.mochyy.mochymusic.crossmix.QoreDjPreviewMode = com.mochyy.mochymusic.crossmix.QoreDjPreviewMode.OVER_MUSIC,
    ): Boolean {
        val deck = host.currentPlayer
        val fx = host.processorFor(deck) ?: return false
        fx.mixerSettings = mixerSettings
        return live && deck.isPlaying && deck.volume > 0f && !isArmingOrRunning && !host.speechAudible() &&
            fx.schedulePreviewFx(++clipToken, style, mode)
    }

    fun stopPreview() {
        host.processorFor(host.currentPlayer)?.stopPreview()
    }

    private fun updateSessionBase(deck: ExoPlayer) {
        val base = sessionBase ?: return
        val fx = host.processorFor(deck) ?: return
        val item = deck.currentMediaItem
        if (baseDeck !== deck || baseItem !== item) {
            base.owner?.sessionBase = null
            fx.sessionBase = base
            base.owner = fx
            baseDeck = deck
            baseItem = item
            basePeriodMs = Double.NaN
            base.sync = null
            basePrepare?.cancel()
        }
        base.audible = deck.isPlaying && deck.volume > 0f
        beatWaitReason = when {
            mixerSettings.beatMuted -> "layer_muted"
            !fx.canRender -> "route_incompatible_format"
            base.sync == null -> "base_free_running"
            else -> null
        }
        val grid = item?.let(analyses::cached)?.takeIf { it.isBeatReliable }
            ?.localGrid(deck.currentPosition) ?: return
        val periodMs = grid.periodMs
        if (abs(basePeriodMs - periodMs) < 5.0) return
        val anchor = grid.snap(deck.currentPosition)
        basePeriodMs = periodMs
        basePrepare?.cancel()
        basePrepare = scope.launch {
            val prior = basePreparedLoop
            val prepared = if (prior != null && abs(prior.periodMs - periodMs) < 5.0) prior
                else withContext(Dispatchers.Default) { base.prepare(periodMs) }
            if (live && sessionBase === base && baseDeck === deck && baseItem === item) {
                basePreparedLoop = prepared
                // A phase anchor comes only from the measured deck currently carrying the base.
                if (abs(prepared.periodMs - periodMs) < 5.0) {
                    base.sync = QoreSessionBase.Sync(prepared, anchor)
                    if (item.mediaId != baseSyncCountedForItem) {
                        baseSyncCountedForItem = item.mediaId
                        beatEligibleCount++
                        beatArmedCount++
                        if (base.audible && !mixerSettings.beatMuted) beatAudibleCount++
                    }
                }
            }
        }
    }

    private fun clearSessionBase() {
        baseLoad?.cancel()
        basePrepare?.cancel()
        sessionBase?.let {
            it.audible = false
            it.owner?.sessionBase = null
            it.owner = null
        }
        sessionBase = null
        baseDeck = null
        baseItem = null
        basePreparedLoop = null
    }

    /** The base follows the audible deck; opening and accent clips use the same mixer separately. */
    private var missedLayerStreak = 0
    private var layerTrackSeen = false
    private var nextIdlePrefersDrop = false
    private var trackCreativeCount = 0
    private var dropEligibleCount = 0
    private var dropArmedCount = 0
    private var dropAudibleCount = 0
    private var fxEligibleCount = 0
    private var fxArmedCount = 0
    private var fxAudibleCount = 0
    private var beatEligibleCount = 0
    private var beatArmedCount = 0
    private var beatAudibleCount = 0
    private var baseSyncCountedForItem: String? = null

    fun tickLiveLayers() {
        if (!live) return
        val deck = host.currentPlayer
        val outgoing = running?.takeUnless { it.released }?.outgoing
        updateSessionBase(outgoing ?: deck)
        val item = deck.currentMediaItem ?: return
        val fx = host.processorFor(deck) ?: return
        if (running?.released == false || !fx.idle) {
            dropWaitReason = "transition_owns_pcm"
            return
        }
        fx.mixerSettings = mixerSettings
        fx.dynamicSessionMixer = true
        if (deck !== layerDeck || item.mediaId != layerMedia?.mediaId ||
            deck.currentMediaItemIndex != layerIndex) {
            layerDeck = deck
            layerMedia = item
            layerIndex = deck.currentMediaItemIndex
            if (layerTrackSeen) missedLayerStreak = if (idleInterventionUsed) 0 else (missedLayerStreak + 1).coerceAtMost(3)
            layerTrackSeen = true
            idleInterventionUsed = false
            trackCreativeCount = 0
            pendingIdleFx = null
            fx.cancelAutomaticFx()
        }
        if (!deck.isPlaying || deck.volume <= 0f) {
            suspendLiveLayers()
            if (deck.volume <= 0f) {
                beatWaitReason = "muted_output"
                dropWaitReason = "muted_output"
            }
            return
        }
        if (!fx.canRender) {
            beatWaitReason = "route_incompatible_format"
            dropWaitReason = "route_incompatible_format"
            return
        }
        if (!openingDone && fx.openingRenderedFor(sessionId)) openingDone = true
        val now = android.os.SystemClock.elapsedRealtime()
        pendingIdleFx?.let { (token, style) ->
            if (fx.audibleIdleFxToken == token && deck.isPlaying && deck.volume > 0f) {
                idleInterventionUsed = true
                trackCreativeCount = (trackCreativeCount + 1).coerceAtMost(com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.MaxCreativePerTrack)
                fxAudibleCount++
                nextIdlePrefersDrop = true
                rotation.record(style)
                recordHistory("live_fx:${style.name}")
                pendingIdleFx = null
            } else if (!fx.fxPreviewActive) pendingIdleFx = null
        }
        val delivered = fx.audibleIdleDropToken
        if (delivered != null && delivered != lastAudibleAccentToken) {
            fx.sessionDropId?.let { id ->
                lastAudibleAccentToken = delivered
                lastSessionAccentAt = now
                idleInterventionUsed = true
                trackCreativeCount = (trackCreativeCount + 1).coerceAtMost(com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.MaxCreativePerTrack)
                dropAudibleCount++
                nextIdlePrefersDrop = false
                if (delivered == sessionId) lastOpeningPresetId = id
                rememberDrop(id)
                recordHistory("${if (delivered == sessionId) "opening" else "accent"}:$id")
            }
        }
        val cached = analyses.cached(item)
        val position = deck.currentPosition
        val durationMs = deck.duration
        if (durationMs <= 0L) return
        val pcmPosition = fx.nextMediaPositionMs ?: return
        val earliest = maxOf(position + 1200L, pcmPosition + 1000L)
        val boundary = plannedFirstMoveMs?.let { (it - 6_000L).coerceAtLeast(0L) }
            ?: fmPlannedBoundary?.takeIf { it.first === deck }?.second
            ?: (durationMs - 16_000L).coerceAtLeast(0L)
        val dropAllowed = !mixerSettings.dropMuted && intensity > 0f
        dropWaitReason = if (dropAllowed) null else "layer_muted"
        if (armed != null) {
            dropWaitReason = "transition_armed"
            return
        }
        if (host.speechAudible()) {
            fx.cancelAutomaticFx()
            if (fx.openingActive) fx.cancelOpening()
            return
        }
        if (idleInterventionUsed || fx.openingActive || fx.idleBeatActive || pendingIdleFx != null) return
        if (!com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.canAddCreativeIntervention(trackCreativeCount, isTransition = false)) return
        if (position < 12_000L) { dropWaitReason = "track_start"; return }
        if (cached == null) { dropWaitReason = "no_analysis"; return }
        val grid = cached.takeIf { it.isBeatReliable }?.localGrid(earliest)
        val anchor = grid?.let {
            val snapped = it.snap(earliest)
            if (snapped >= earliest) snapped else (snapped + it.periodMs).toLong()
        } ?: earliest
        val fxAllowed = mixerSettings.effectiveFxDepth > 0f
        val dropCooldownOk = !openingDone || now - lastSessionAccentAt >= 20_000L
        val preferDrop = !openingDone && dropAllowed ||
            com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.alternatePrefersDrop(
                dropAllowed = dropAllowed,
                fxAllowed = fxAllowed,
                dropCooldownElapsed = dropCooldownOk,
                nextIsDropTurn = nextIdlePrefersDrop,
            )
        val energy = cached.energyAround(earliest + 2_500L, 5_000L)
        fun checkWindow(durationMs: Long, effectStartMs: Long): Boolean {
            val winSec = com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.windowSeconds(durationMs)
            val endMs = effectStartMs + winSec * 1_000L + 1_000L
            if (endMs >= boundary) {
                dropWaitReason = "boundary_reserved"
                return false
            }
            // Drops begin at the next PCM buffer, not the future beat anchor.
            // Include both the audible/playback cursor and render cursor up to the
            // effect end, rather than approving only a later quiet window.
            val from = (minOf(position, pcmPosition) / 1000L).toInt()
            val to = (endMs / 1000L).toInt()
            val verdict = com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.evaluate(
                cached.vocal, from, to, energy, missedLayerStreak
            )
            if (!verdict.ok) {
                if (dropAllowed) dropWaitReason = verdict.reason
                return false
            }
            return true
        }
        fun tryScheduleDrop(): Boolean {
            if (!dropAllowed || !dropCooldownOk) return false
            val family = if (!openingDone) CrossmixDjDrops.Family.SHORT else null
            val exclude = if (!openingDone) recentDropIds.toList() + listOfNotNull(lastOpeningPresetId) else recentDropIds
            val preset = CrossmixDjDrops.selectWeightedPreset(family, exclude, energy, missedLayerStreak > 0)
            if (!checkWindow(preset.durationMs.toLong(), maxOf(position, pcmPosition))) return false
            dropEligibleCount++
            val token = if (!openingDone) sessionId else Long.MIN_VALUE + ++clipToken
            if (!fx.scheduleOpening(token, presetId = preset.id, intensity = intensity)) return false
            dropArmedCount++
            return true
        }
        fun tryScheduleFx(): Boolean {
            if (!fxAllowed) return false
            val fxDurationMs = ((grid?.periodMs ?: 600.0) * 4.0).toLong().coerceIn(1_800L, 5_000L)
            if (!checkWindow(fxDurationMs, anchor)) return false
            val style = CrossmixDjBrain.idleCreativeStyle(
                energy = energy,
                gridReliable = grid != null,
                last = rotation.snapshot().lastOrNull()?.let { MergeFxFamily.of(it) },
                planned = plannedPair?.family,
                seed = item.mediaId.hashCode() + fxArmedCount,
                relaxed = missedLayerStreak >= 1,
            ) ?: return false
            fxEligibleCount++
            val token = Long.MIN_VALUE + ++clipToken
            if (fx.scheduleAutomaticFx(token, style, grid?.periodMs, anchor.toDouble())) {
                fxArmedCount++
                pendingIdleFx = token to style
                return true
            }
            return false
        }
        // Opening, Drops and continuous music FX share a single mid-song slot;
        // the second creative intervention stays reserved for the transition.
        if (preferDrop) {
            if (!tryScheduleDrop()) tryScheduleFx()
        } else {
            if (!tryScheduleFx()) tryScheduleDrop()
        }
    }

    private fun pairSnapshot(session: Running): DjQorePair? {
        val pair = session.pair ?: return null
        val fx = session.outProcessor
        val meters = fx.layerTelemetry()
        return DjQorePair(pair.pairId, sessionId, pair.transportEpoch, pair.style, pair.family,
            pair.beatMatched, pair.targetPeakTempo.takeIf { it > 1f },
            session.peakAccepted.takeIf { it > 0f }, fx.renderedDropId,
            instruments = if (fx.renderedBeatPlayer || session.inProcessor.renderedBeatPlayer) "BeatPlayer" else null,
            dropRms = meters.drop.rms.takeIf { meters.drop.samples > 0 },
            dropPeak = meters.drop.peak.takeIf { meters.drop.samples > 0 },
            beatRms = meters.beat.rms.takeIf { meters.beat.samples > 0 },
            beatPeak = meters.beat.peak.takeIf { meters.beat.samples > 0 },
            fallbackReason = if (session.tempoRefused) "tempo_refused" else pair.fallbackReason,
            dryRms = meters.dry.rms.takeIf { meters.dry.samples > 0 },
            wetRms = meters.wet.rms.takeIf { meters.wet.samples > 0 },
            masterPeak = meters.master.peak.takeIf { meters.master.samples > 0 })
    }

    private val eventHistory = ArrayDeque<String>()
    private fun recordHistory(entry: String) {
        if (eventHistory.lastOrNull() == entry) return
        eventHistory.addLast(entry)
        while (eventHistory.size > 12) eventHistory.removeFirst()
    }

    fun monitor(blocked: String?): DjQoreMonitorSnapshot {
        val deck = host.currentPlayer
        val next = host.nextIndex().takeIf { it in 0 until deck.mediaItemCount }?.let(deck::getMediaItemAt)
        val run = running
        val a = run?.outgoing ?: deck
        val b = run?.incoming
        val ca = a.currentMediaItem?.let(analyses::cached)
        val cb = (b?.currentMediaItem ?: next)?.let(analyses::cached)
        val state = brain.monitorState()
        val idleFx = host.processorFor(deck)?.takeIf { live && run == null }
        val beatBus = (sessionBase?.owner ?: idleFx)?.beatBusTelemetry()
        val dropBus = idleFx?.sessionDropBusTelemetry()
        val prevBus = idleFx?.previewBusTelemetry()
        val outReason = a.currentMediaItem?.let(analyses::diagnoseRhythm)
        val inReason = (b?.currentMediaItem ?: next)?.let { item ->
            val rhythm = analyses.diagnoseRhythm(item)
            if (b == null && rhythm != "ready" && nextRhythm.task?.isActive != true) {
                host.nextRhythmBlock(item) ?: rhythm
            } else rhythm
        }
        return DjQoreMonitorSnapshot(state.phase, deck.playbackParameters.speed.takeIf { live },
            QoreSessionTempo.Base.takeIf { live }, ca?.bpm, cb?.bpm, ca?.bpmConfidence, cb?.bpmConfidence,
            next?.mediaMetadata?.title?.toString(), plannedSegmentStartMs, plannedPair,
            run?.let(::pairSnapshot), lastPair, state.sessionTransitions, blocked,
            if (ca?.isBeatReliable != true) "outgoing_grid_unavailable" else if (cb?.isBeatReliable != true && next != null) "incoming_grid_unavailable" else state.fallbackReason,
            a.playbackParameters.speed.takeIf { a.isPlaying && a.volume > 0f },
            b?.takeIf { it.isPlaying && it.volume > 0f }?.playbackParameters?.speed, sessionId, epoch,
            sessionBeatRms = beatBus?.activeRms?.takeIf { beatBus.peak > 0.001f },
            sessionBeatPeak = beatBus?.peak?.takeIf { it > 0.001f },
            sessionDrop = idleFx?.sessionDropId,
            sessionDropRms = dropBus?.activeRms?.takeIf { dropBus.peak > 0.001f } ?: idleFx?.takeIf { it.sessionDropId != null }?.sessionDropRms,
            sessionDropPeak = dropBus?.peak?.takeIf { it > 0.001f } ?: idleFx?.takeIf { it.sessionDropId != null }?.sessionDropPeak,
            sessionBeatPattern = idleFx?.idleBeatPattern,
            lastPreviewDrop = idleFx?.lastPreviewDropId,
            lastPreviewRms = prevBus?.activeRms?.takeIf { prevBus.peak > 0.001f } ?: idleFx?.takeIf { it.lastPreviewDropId != null }?.lastPreviewRms,
            lastPreviewPeak = prevBus?.peak?.takeIf { it > 0.001f } ?: idleFx?.takeIf { it.lastPreviewDropId != null }?.lastPreviewPeak,
            outgoingAnalysisReason = outReason,
            incomingAnalysisReason = inReason,
            history = eventHistory.toList(),
            beatBus = beatBus?.copy(reason = beatWaitReason),
            sessionDropBus = dropBus?.copy(reason = dropWaitReason),
            previewBus = prevBus,
            dropLayerCounts = QoreDjLayerCounts(dropEligibleCount, dropArmedCount, dropAudibleCount),
            fxLayerCounts = QoreDjLayerCounts(fxEligibleCount, fxArmedCount, fxAudibleCount),
            beatLayerCounts = QoreDjLayerCounts(beatEligibleCount, beatArmedCount, beatAudibleCount),
            pairDiagnostics = planningLedger.snapshot())
    }


    private var rhythmWatchJob: Job? = null
    private var planningEvidence: Pair<TrackAnalysis?, TrackAnalysis?>? = null
    private val nextRhythm = RhythmRequest()
    private val currentRhythm = RhythmRequest()

    private class RhythmRequest {
        var source: String? = null
        var task: Job? = null
        var confirmedAt = 0L
        var retryAt = 0L
        var finished = false

        fun reset(next: String? = null) {
            task?.cancel()
            task = null
            source = next
            confirmedAt = android.os.SystemClock.elapsedRealtime()
            retryAt = 0L
            finished = false
        }
    }

    /** Queue ownership is independent of an optional transition plan or vocal reservation. */
    fun confirmNextRhythm() {
        if (!live) return
        val deck = host.currentPlayer
        val index = host.nextIndex()
        val next = if (index in 0 until deck.mediaItemCount && index != deck.currentMediaItemIndex) {
            deck.getMediaItemAt(index)
        } else null
        val nextSource = next?.let(analyses::rhythmSourceKey)
        if (nextRhythm.source != nextSource) nextRhythm.reset(nextSource)
        val current = deck.currentMediaItem
        val currentSource = current?.let(analyses::rhythmSourceKey)
        if (currentRhythm.source != currentSource) currentRhythm.reset(currentSource)
        if (!deck.playWhenReady) return

        val now = android.os.SystemClock.elapsedRealtime()
        if (next != null && NativeAnalysisPolicy.rhythmHeadReady(analyses.cached(next))) nextRhythm.finished = true
        val currentNeedsFastHead = current != null && !NativeAnalysisPolicy.rhythmHeadReady(analyses.cached(current))
        if (next != null && nextSource != null && nextRhythm.canStart(now) &&
            armed == null && host.nextRhythmAllowed(next) && analyses.canStartRhythmNow(next)) {
            // B's short head must not queue behind a full A decode, but never preempt A's own
            // fast 20s head decode or a blocked next-track request (reduces interrupted decodes).
            if (!currentNeedsFastHead) {
                currentRhythm.task?.cancel()
                currentRhythm.task = null
                requestRhythm(nextRhythm, next, nextSource, wholeTrack = false)
            }
        }
        val prefixGrace = nextRhythm.source != null && !nextRhythm.finished && !currentNeedsFastHead &&
            next != null && analyses.remainingCooldownMs(next) == 0L && now - nextRhythm.confirmedAt < RhythmRetryDelayMs
        if (!prefixGrace && nextRhythm.task?.isActive != true && current != null && currentSource != null &&
            currentRhythm.canStart(now) && analyses.canStartRhythmNow(current)) {
            requestRhythm(currentRhythm, current, currentSource, wholeTrack = !currentNeedsFastHead)
        }
    }

    private fun RhythmRequest.canStart(now: Long) = task?.isActive != true && !finished && now >= retryAt

    private fun requestRhythm(request: RhythmRequest, item: MediaItem, source: String, wholeTrack: Boolean) {
        request.task = scope.launch {
            analyses.analyze(item, wholeTrack, rhythmRequired = true, earlyReturnOnReliableHead = !wholeTrack)
            if (request.source == source) {
                val cached = analyses.cached(item)
                val reason = analyses.diagnoseRhythm(item)
                val lastFailure = analyses.lastFailure(item.mediaId)
                val needsFullPromotion = !wholeTrack && NativeAnalysisPolicy.rhythmHeadReady(cached) && cached?.complete != true
                val retryable = needsFullPromotion ||
                    reason in setOf("budget_paused", "retry_cooldown", "queue_full") ||
                    lastFailure in setOf("budget_paused", "retry_cooldown", "queue_full")
                request.finished = !retryable
                val cooldown = analyses.remainingCooldownMs(item)
                request.retryAt = android.os.SystemClock.elapsedRealtime() +
                    if (needsFullPromotion) 400L else maxOf(RhythmRetryDelayMs, cooldown + 250L)
            }
        }
    }

    fun liveMode(enabled: Boolean) {
        if (live == enabled) return
        live = enabled
        immediate = false
        val deck = host.currentPlayer
        if (enabled) {
            sessionId++
            sinceDrop = 0
            dropIndex = 0
            lastEvidence = ""
            eventHistory.clear()
            brain.resetSession()
            brain.activate()
            openingDone = false
            nextIdlePrefersDrop = false
            trackCreativeCount = 0
            dropEligibleCount = 0; dropArmedCount = 0; dropAudibleCount = 0
            fxEligibleCount = 0; fxArmedCount = 0; fxAudibleCount = 0
            beatEligibleCount = 0; beatArmedCount = 0; beatAudibleCount = 0
            baseSyncCountedForItem = null
            lastAudibleAccentToken = null
            lastSessionAccentAt = android.os.SystemClock.elapsedRealtime() - 25_000L
            recentDropIds.clear()
            beatWaitReason = "preparing_base"
            plannedPair = null
            lastPair = null
            host.processorFor(deck)?.let { it.mixerSettings = mixerSettings; it.dynamicSessionMixer = true }
            if (running != null) abortRunning("DJ QORE enabled") else cancelPending()
            startRhythmWatch()
            val token = sessionId
            baseLoad = scope.launch {
                val pcm = withContext(Dispatchers.IO) { CrossmixDjDrops.loadBasePcm() }
                if (live && sessionId == token) {
                    if (pcm == null) beatWaitReason = "audio_file_unavailable"
                    else {
                        sessionBase = QoreSessionBase(token, pcm)
                        updateSessionBase(host.currentPlayer)
                    }
                }
            }
            schedule()
        } else {
            clearSessionBase()
            rhythmWatchJob?.cancel()
            rhythmWatchJob = null
            nextRhythm.reset()
            currentRhythm.reset()
            eventHistory.clear()
            host.processorFor(deck)?.let {
                it.cancelOpening()
                it.cancelIdleBeat()
                it.dynamicSessionMixer = false
            }
            layerDeck?.takeIf { it !== deck }?.let(host::processorFor)?.let {
                it.cancelOpening()
                it.cancelIdleBeat()
                it.dynamicSessionMixer = false
            }
            layerDeck = null
            layerMedia = null
            layerIndex = C.INDEX_UNSET
            pendingIdleFx = null
            idleInterventionUsed = false
            layerTrackSeen = false
            missedLayerStreak = 0
            nextIdlePrefersDrop = false
            trackCreativeCount = 0
            baseSyncCountedForItem = null
            userBaseParameters = null
            plannedPair = null
            plannedSegmentStartMs = null
            plannedFirstMoveMs = null
            lastUnresolvedReason = null
            planningLedger.reset()
            openingDone = false
            beatWaitReason = null
            dropWaitReason = null
            if (running?.djOwned == true) abortRunning("DJ QORE off")
            else if (running == null) cancelPending()
            brain.deactivate()
        }
    }

    private fun startRhythmWatch() {
        rhythmWatchJob?.cancel()
        rhythmWatchJob = scope.launch {
            analyses.rhythmUpdates.collect { updatedMediaId ->
                if (!live || running != null || armed != null || speedRamp != null ||
                    plannedPair?.beatMatched == true || planningEvidence == null) return@collect
                val player = host.currentPlayer
                val current = player.currentMediaItem ?: return@collect
                val nextIdx = host.nextIndex()
                val next = if (nextIdx in 0 until player.mediaItemCount) player.getMediaItemAt(nextIdx) else null
                if ((updatedMediaId == current.mediaId || updatedMediaId == next?.mediaId) &&
                    planningEvidence != (analyses.cached(current) to next?.let(analyses::cached))) {
                    planningKey = null
                    schedule()
                }
            }
        }
    }

    fun liveReport(): String {
        val deck = host.currentPlayer
        val next = host.nextIndex()
        val title = if (next in 0 until deck.mediaItemCount) deck.getMediaItemAt(next).mediaMetadata.title else null
        val output = host.processorFor(deck)
        val opening = output?.renderedDropId?.let { "$it RMS ${output.dropRms} peak ${output.dropPeak}" }
        return listOfNotNull(title, lastStatus, brain.monitorState(), opening, lastEvidence).joinToString("\n")
    }

    val mixNowPending get() = immediate

    fun mixNow() {
        if (!live || running != null || host.nextIndex() == C.INDEX_UNSET) return
        immediate = !immediate
        onSettingsChanged()
    }

    fun pauseLive() {
        if (live) host.processorFor(host.currentPlayer)?.cancelAutomaticFx()
        if (running?.djOwned == true) abortRunning("pause")
        if (live && speedRamp != null) cancelPending()
    }

    private var lastStatus = ""
    // the test tool's jump to just before the next planned hand-over
    private var testJump = false
    private var selfSeeking = false

    // how long play() takes to be heard, learnt from each transition's first beat-lock reading and kept across launches
    private var startLatencyMs = host.learnedStartLatencyMs() ?: DefaultStartLatencyMs

    /** the outgoing song brought up to a faster next song's tempo, and the speed it goes back to if the mix is called off */
    private class SpeedRamp(val player: ExoPlayer, val base: PlaybackParameters) {
        var lastSet = base.speed
    }

    private var speedRamp: SpeedRamp? = null

    // the phone's audio track wouldn't take a tempo change once, so mixes are planned at the songs' own speeds from then on
    private var trackSpeedRefused = false

    // the listener's settings, with tempo changes left out on a phone that can't play them
    private fun plannerSettings(): CrossmixSettings = host.settings().let {
        if (trackSpeedRefused) it.copy(stretches = false) else it
    }
    private val wakeSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val isTransitioning: Boolean get() = running != null
    val isArmingOrRunning: Boolean get() = running != null || armed != null

    /** A previous DJ transfer may have finished audio while its slow tempo settle
     * still owns the current player. A checked fallback may end that tail only. */
    internal fun finishDjTailForFallback(deck: ExoPlayer): Boolean {
        if (!live || armed != null || host.currentPlayer !== deck) return false
        val prior = running ?: return true
        if (prior.incoming !== deck || !prior.released || prior.awaitingEffects) return false
        prior.jobs.forEach { it.cancel() }
        prior.inProcessor.clear()
        running = null
        deck.playbackParameters = prior.base
        return true
    }
    // FM may play over the single incoming deck while its tempo settles. Do not
    // confuse that tail of a session with an actual two-deck overlap.
    val isFmTransitionBlocked: Boolean get() =
        com.mochyy.mochymusic.playback.dj.FmTransitionPolicy.blocks(armed != null, running?.let { !it.released || it.awaitingEffects } == true)

    // wakes a sleeping wait when playback resumes, seeks, or changes speed
    fun nudge() {
        wakeSignal.tryEmit(Unit)
    }

    // every decision as a line for the settings screen and logcat, info level logs stay in release builds so it can be read off a real phone
    private fun report(status: String, quietWhileMixing: Boolean = false) {
        android.util.Log.i(Tag, status)
        if (quietWhileMixing && running != null && running?.released == false) return
        if (status == lastStatus) return
        lastStatus = status
        host.onStatus(status)
    }

    private fun voiceSource(lyrics: String?, analysis: com.mochyy.mochymusic.crossmix.TrackAnalysis?): String = when {
        lyrics != null && Regex("""\[\d{1,2}:\d{2}""").containsMatchIn(lyrics) -> "synced lyrics"
        analysis?.vocal?.isNotEmpty() == true -> "the sound"
        else -> "a guess"
    }

    private fun clock(ms: Double): String {
        val total = (ms / 1_000).toLong().coerceAtLeast(0L)
        return "%d:%02d".format(total / 60, total % 60)
    }

    private class Running(
        val plan: CrossmixPlan,
        val outgoing: ExoPlayer,
        val incoming: ExoPlayer,
        val outProcessor: CrossmixTransitionAudioProcessor,
        val inProcessor: CrossmixTransitionAudioProcessor,
        var base: PlaybackParameters,
        val automatic: Boolean,
        val performance: Boolean,
        val rotate: Boolean,
        val djOwned: Boolean,
    ) {
        val jobs = ArrayList<Job>()
        var pair: DjTransitionPlan? = null
        var tempoRefused = false
        var tempoModeChanged = false
        var peakAccepted = 0f
        var dropRecorded = false
        var recorded = false
        var overlapObserved = false
        var awaitingEffects = performance
        var released = false
        var tempoSettled = false
        var lastSetSpeed = 0f
        var lastSetOutSpeed = 0f
    }

    /** called whenever the playing song, its position or its state may have changed */
    fun schedule() {
        confirmNextRhythm()
        val activeRunning = running
        val player = host.currentPlayer
        val item = player.currentMediaItem ?: return if (activeRunning == null) cancelPending() else Unit
        val duration = player.duration
        if (duration == C.TIME_UNSET) return if (activeRunning == null) cancelPending() else Unit
        val nextIndex = host.nextIndex()
        if (nextIndex == C.INDEX_UNSET) {
            if (activeRunning == null) {
                host.crossmixBlocker(hasCustomTransition = false)?.let { report(it); return cancelPending() }
                report("Nothing queued after this song")
                cancelPending()
            }
            return
        }
        val next = player.getMediaItemAt(nextIndex)
        val custom = host.customTransition(item.mediaId, next.mediaId)
        // while a previous transition still finishes on the player, plan and pre prepare the next track right away for custom mix it transitions so short chained ones are ready befor the cue point
        if (activeRunning != null) {
            if (activeRunning.incoming !== player) return
            if (custom == null && (!activeRunning.released || activeRunning.awaitingEffects)) return
        }
        host.crossmixBlocker(hasCustomTransition = custom != null)?.let { reason ->
            report(reason, quietWhileMixing = true)
            return cancelPending()
        }
        val minTrackMs = if (custom != null) MixItLimits.MinTrackMs else MinTrackMs
        if (duration < minTrackMs) {
            report("This song is too short to mix", quietWhileMixing = true)
            return cancelPending()
        }
        val pairKey = if (live) "${analyses.rhythmSourceKey(item)}→${analyses.rhythmSourceKey(next)}"
            else "${item.mediaId}→${next.mediaId}"
        val key = "$pairKey@$nextIndex#${custom?.updatedAt ?: 0L}"
        // wait until playback actually starts so opening the app paused doesn't decode audio and fetch lyrics
        if (!player.isPlaying && !player.playWhenReady && !testJump && activeRunning == null) return
        // decided already, planned or armed or found unmixable; if an earlier DJ attempt returned
        // unresolved without promoting or falling back, retry with bounded backoff then fall back.
        if (key == planningKey) {
            if (live && custom == null && planningJob?.isActive != true && running == null && armed == null) {
                val now = android.os.SystemClock.elapsedRealtime()
                when (planningLedger.decide(key, now)) {
                    com.mochyy.mochymusic.crossmix.CrossmixPlanningLedger.Decision.RETRY -> {
                        planningKey = null
                    }
                    com.mochyy.mochymusic.crossmix.CrossmixPlanningLedger.Decision.FALLBACK -> {
                        report("DJ QORE · reintentos agotados; intentando fundido", quietWhileMixing = true)
                        handoffToFallback(player, nextIndex, "planning_exhausted")
                        return
                    }
                    com.mochyy.mochymusic.crossmix.CrossmixPlanningLedger.Decision.SKIP -> return
                }
            } else {
                return
            }
        }
        cancelPending()
        if (live && custom == null) {
            brain.transitionTo(DjSessionPhase.SELECT)
            brain.transitionTo(DjSessionPhase.PREPARE)
            planningLedger.begin(key, android.os.SystemClock.elapsedRealtime())
        }
        lastUnresolvedReason = null
        planningKey = key
        val jump = testJump
        testJump = false
        planningJob = scope.launch {
            try {
                prepareTransition(player, item, next, nextIndex, duration, jump, custom)
                if (live && custom == null && planningKey == key && running == null && armed == null &&
                    !planningLedger.isTerminalFor(key)
                ) {
                    val reason = lastUnresolvedReason ?: "early_return"
                    planningLedger.unresolved(key, reason, android.os.SystemClock.elapsedRealtime())
                    brain.transitionTo(DjSessionPhase.READY, reason)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                // Optional planning/preparation must not strand the current deck in its ramp
                // or leave a silent armed player. Never interfere with a promoted session.
                android.util.Log.w(Tag, "CrossMix preparation failed", error)
                if (running == null && stillCurrent(player, item)) {
                    armed?.let(::giveUp)
                    host.processorFor(player)?.clear()
                    restoreSpeed()
                    report("CrossMix no pudo preparar la transición; reproducción normal")
                    if (custom == null && nextIndex in 0 until player.mediaItemCount &&
                        host.nextIndex() == nextIndex && player.getMediaItemAt(nextIndex).mediaId == next.mediaId) {
                        handoffToFallback(player, nextIndex, "prepare_exception")
                    } else if (live) {
                        brain.transitionTo(DjSessionPhase.RECOVER, "prepare_exception")
                    }
                }
            }
        }
    }

    /** the listener moved the playhead: a planned transition is re-timed, a running one ends cleanly */
    fun onUserSeek() {
        if (selfSeeking) return
        immediate = false
        if (live) {
            host.processorFor(host.currentPlayer)?.cancelOpening()
            host.processorFor(host.currentPlayer)?.cancelIdleBeat()
            host.processorFor(host.currentPlayer)?.cancelAutomaticFx()
            baseItem = null
        }
        if (running != null) abortRunning("seek") else { cancelPending(); schedule() }
    }

    // for trying a mix out without sitting through the song, plans the hand over as usual then jumps to a few seconds before the next song gets ready
    fun testMix() {
        if (running != null) abortRunning("test")
        // a test always says what it found, even when it's the same line as last time
        lastStatus = ""
        cancelPending()
        testJump = true
        schedule()
        testJump = false
    }

    /** the song changed under us (a skip, a queue edit) */
    fun onItemChanged() {
        immediate = false
        if (running != null) abortRunning("item changed") else cancelPending()
    }

    /** the listener changed how mixes are made: a planned one is planned again their way, a running one finishes as it is */
    fun onSettingsChanged() {
        cancelPending()
        schedule()
    }

    fun release() {
        rotation.clear()
        clearSessionBase()
        rhythmWatchJob?.cancel()
        nextRhythm.reset()
        currentRhythm.reset()
        planningLedger.reset()
        cancelPending()
        running?.let { abortRunning("service released") }
        retiringJobs.toList().forEach { it.cancel() }
        retiringJobs.clear()
        val leftover = retiringPlayers.toList()
        retiringPlayers.clear()
        leftover.forEach { runCatching { host.release(it) } }
        userBaseParameters = null
    }

    private fun cancelPending(clearCurrentProcessor: Boolean = true) {
        val hadArmed = armed != null || speedRamp != null
        plannedPair = null
        planningJob?.cancel()
        lookaheadAnalysisJob?.cancel()
        lookaheadAnalysisJob = null
        planningJob = null
        planningKey = null
        planningEvidence = null
        fmPlannedBoundary = null
        plannedSegmentStartMs = null
        plannedFirstMoveMs = null
        lastUnresolvedReason = null
        restoreSpeed()
        armed?.let(::giveUp)
        // the outgoing side is only armed right before the hand over, so if a transition was called off after that the song plays on untouched
        if (clearCurrentProcessor && running == null && (!live || hadArmed)) {
            host.processorFor(host.currentPlayer)?.clear()
        }
        if (running == null) {
            userBaseParameters = null
            if (live && brain.monitorState().phase in setOf(DjSessionPhase.SELECT, DjSessionPhase.PREPARE, DjSessionPhase.ARMED)) {
                brain.transitionTo(DjSessionPhase.READY)
            }
        }
    }

    private suspend fun prepareTransition(
        outgoing: ExoPlayer,
        item: MediaItem,
        next: MediaItem,
        nextIndex: Int,
        durationMs: Long,
        testJump: Boolean,
        custom: PlaylistTransition? = null,
    ) {
        report(
            if (custom != null) "Preparing Mix It transition…" else "Listening to this song and the next one…",
            quietWhileMixing = true,
        )
        val outgoingIndex = outgoing.currentMediaItemIndex
        fun samePair() = !live || stillDjPair(outgoing, item, outgoingIndex, next, nextIndex)
        if (!samePair()) return
        var lookaheadTrack: Pair<MediaItem, Boolean>? = null
        // If a nearby chained custom transition needs a third track, prepare only after the current pair.
        if (custom != null) {
            val thirdIndex = host.nextIndexAfter(nextIndex)
            if (thirdIndex != C.INDEX_UNSET && thirdIndex in 0 until outgoing.mediaItemCount) {
                val third = outgoing.getMediaItemAt(thirdIndex)
                val nextCustom = host.customTransition(next.mediaId, third.mediaId)
                if (nextCustom != null && nextCustom.outStartMs - custom.inStartMs <= ChainedPreAnalyzeWindowMs) {
                    // A third track is optional. Run after the current pair (see below), not ahead of it.
                    lookaheadTrack = third to (nextCustom.inStartMs > 110_000L)
                }
            }
        }

        val startedAt = System.currentTimeMillis()
        // lyrics come over the network while the audio is analysed (only needed for auto planning)
        suspend fun optionalLyrics(track: MediaItem): String? = try {
            host.lyrics(track)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Network or provider errors are not playback errors; the native audio analysis still works.
            android.util.Log.w(Tag, "Optional transition lyrics unavailable", error)
            null
        }
        val outLyrics = if (custom == null && !live) scope.async { optionalLyrics(item) } else null
        val inLyrics = if (custom == null && !live) scope.async { optionalLyrics(next) } else null
        var plan = try {
            val inNeedsWholeTrack = custom != null && custom.inStartMs > 110_000L
            val (outAnalysis, inAnalysis) = if (custom != null) {
                // custom transitions must never blow past the start waiting on slow network decoding, so read the disk cache fast or bound the wait by the runway left
                val budgetMs = customAnalysisBudgetMs(
                    outStartMs = custom.outStartMs,
                    currentPositionMs = outgoing.currentPosition,
                    speed = outgoing.playbackParameters.speed,
                    testJump = testJump,
                )
                val cachedOut = analyses.cached(item)?.takeIf { it.complete }
                val cachedIn = analyses.cached(next)?.takeIf { !inNeedsWholeTrack || it.complete }
                if (cachedOut != null && cachedIn != null) {
                    cachedOut to cachedIn
                } else {
                    coroutineScope {
                        val outJob = async {
                            cachedOut
                                ?: (if (budgetMs > 0L) withTimeoutOrNull(budgetMs) { analyses.analyze(item, wholeTrack = true) } else null)
                                ?: withContext(Dispatchers.IO) { analyses.cachedFromDisk(item) }
                        }
                        val inJob = async {
                            cachedIn
                                ?: (if (budgetMs > 0L) withTimeoutOrNull(budgetMs) { analyses.analyze(next, wholeTrack = inNeedsWholeTrack) } else null)
                                ?: withContext(Dispatchers.IO) { analyses.cachedFromDisk(next) }
                        }
                        outJob.await() to inJob.await()
                    }
                }
            } else if (live) {
                // Provisional mix plans never wait for remote sources. The independent
                // analysis jobs can upgrade this plan until either deck is armed.
                (analyses.cached(item) to analyses.cached(next)).also { planningEvidence = it }
            } else {
                coroutineScope {
                    val inJob = async {
                        analyses.analyze(
                            next,
                            wholeTrack = false,
                        )
                    }
                    val outJob = async {
                        analyses.analyze(
                            item,
                            wholeTrack = true,
                        )
                    }
                    outJob.await() to inJob.await()
                }
            }
            val took = (System.currentTimeMillis() - startedAt) / 1_000f
            android.util.Log.i(
                Tag,
                "analysed in %.1f s: this %s bpm (%.2f), next %s bpm (%.2f)".format(
                    took, outAnalysis?.bpm?.let { "%.1f".format(it) } ?: "?", outAnalysis?.bpmConfidence ?: 0f,
                    inAnalysis?.bpm?.let { "%.1f".format(it) } ?: "?", inAnalysis?.bpmConfidence ?: 0f,
                ) + (analyses.lastFailure(item.mediaId)?.let { " · this failed: $it" } ?: "") +
                    (analyses.lastFailure(next.mediaId)?.let { " · next failed: $it" } ?: ""),
            )

            if (custom != null) {
                withContext(Dispatchers.Default) {
                    MixItPlanner.buildPlan(
                        transition = custom,
                        outDurationMs = durationMs,
                        inDurationMs = inAnalysis?.analyzedMs?.takeIf { inAnalysis.complete } ?: 0L,
                        outAnalysis = outAnalysis,
                        inAnalysis = inAnalysis,
                    )
                }
            } else {
                // an album that runs straight from one track into the next is alredy continuous, any mix would only break it so it plays gapless as recorded;
                // when DJ QORE is active, eligible same-album tracks must still be mixed rather than stalling in Preparing.
                val album = host.albumOf(outgoing.currentMediaItemIndex)
                if (!live && album != null && album == host.albumOf(nextIndex) && outAnalysis != null && inAnalysis != null &&
                    outAnalysis.complete && outAnalysis.trailingSilenceStartMs >= durationMs - SeamlessMs &&
                    inAnalysis.leadingSilenceEndMs <= SeamlessMs
                ) {
                    report("Continuous album: playing straight through", quietWhileMixing = true)
                    return
                }

                val lyricsBudgetMs = if (live) 1_800L else 10_000L
                val outText = withTimeoutOrNull(lyricsBudgetMs) { outLyrics?.await() }
                val inText = withTimeoutOrNull(lyricsBudgetMs) { inLyrics?.await() }
                val settings = plannerSettings()
                android.util.Log.i(
                    Tag,
                    "voices from: this ${voiceSource(outText, outAnalysis)}, next ${voiceSource(inText, inAnalysis)}; settings $settings",
                )
                // a few thousand candidate mixes are scored, so off the main thread
                withContext(Dispatchers.Default) {
                    CrossmixPlanner.plan(
                        outgoing = CrossmixTrackInput(item.mediaId, durationMs, outAnalysis, outText),
                        incoming = CrossmixTrackInput(next.mediaId, 0L, inAnalysis, inText),
                        settings = settings,
                        tasteBias = taste::biasFor,
                        history = if (settings.profile == CrossmixProfile.Original) emptyList() else rotation.snapshot(),
                        requireAudibleOverlap = live,
                    )
                }
            }
        } finally {
            outLyrics?.cancel()
            inLyrics?.cancel()
        }
        lookaheadTrack?.let { (track, whole) ->
            lookaheadAnalysisJob?.cancel()
            lookaheadAnalysisJob = scope.launch {
                if (analyses.optionalPrefetchAllowed()) analyses.analyze(track, whole)
            }
        }
        if (!samePair()) { lastUnresolvedReason = "pair_changed"; return }
        // keep the listener's true speed and pitch across chained transitions instead of reading the first one's beat matched incoming speed as their base
        val base = if (live) host.baseParameters()
            else running?.base ?: userBaseParameters ?: host.baseParameters().also { userBaseParameters = it }
        if (custom != null && !testJump) {
            val prevEnd = running?.takeIf { it.incoming === outgoing }?.let { it.plan.inMediaAt(it.plan.effectiveLengthBeats) }
            plan = fitCustomPreRoll(plan, outgoing.currentPosition, prevEnd)
        }
        val settings = host.settings()
        if (custom == null && settings.profile == CrossmixProfile.Performance) {
            if (live && immediate) {
                // Advance the window, never the playhead. Keep the analyzed B cue.
                val earliest = outgoing.currentPosition + 10_000L
                val start = analyses.cached(item.mediaId)?.barStartsMs()?.firstOrNull { it >= earliest }
                    ?: earliest.takeUnless { plan.beatMatched }
                if (start != null && start < plan.outStartMs)
                    plan = plan.copy(outStartMs = start, targetPeakTempo = 1f)
            }
            plannedSegmentStartMs = plan.inStartMs
            if (live) {
                plannedPair = DjQorePair("$sessionId:${item.mediaId}→${next.mediaId}", sessionId, epoch,
                    plan.style, MergeFxFamily.of(plan.style), plan.beatMatched,
                    plan.targetPeakTempo.takeIf { it > 1f }, fallbackReason = plan.fallbackReason)
                planningLedger.mark(com.mochyy.mochymusic.crossmix.DjPairStage.PLANNED, android.os.SystemClock.elapsedRealtime())
            }
            host.onPerformancePlan()
        }
        report(
            "${plan.displayLabel} at ${clock(plan.outStartMs.toDouble())}" +
                (if (custom != null) ", Mix It" else if (settings.style != null && plan.style == settings.style) ", your pick" else "") +
                (if (plan.beatMatched) ", beat-matched" else "") +
                (if (plan.yieldAmount > 0f) ", voices kept apart" else "") +
                (if (plan.inCueMs > 1_000) ", landing on ${clock(plan.inCueMs.toDouble())} of the next" else ""),
            quietWhileMixing = true,
        )
        android.util.Log.i(
            Tag,
            "plan: %s %.1f beats from %d ms, swap on beat %.1f, beat %.1f ms, lands at %d ms, start beat %.1f, speed in %.4f out %.4f, yield %.2f".format(
                plan.displayLabel, plan.effectiveLengthBeats, plan.outStartMs, plan.effectiveSwapBeat, plan.outBeatMs, plan.inCueMs,
                plan.inStartBeat, plan.inSpeed, plan.outSpeed, plan.yieldAmount,
            ),
        )

        // the earliest moment either side does anything, the outgoing effects strat at beat 0 and the next player may start a little before on a silent run up
        val firstMoveMs = plan.outMediaAt(min(plan.inStartBeat, 0f))
        plannedFirstMoveMs = firstMoveMs.toLong().coerceAtLeast(0L)
        // outgoing song adapts gently to Song 2's tempo over a few beats, before the next one is even prepared
        // Preserve the original tempo-ramp timing; early arming is for un-stretched outgoing decks.
        val armLeadMs = if (live && custom == null) {
            // Source-media runway contracts at accelerated playback. Give the confirmed
            // deck the existing upper preparation budget, even when matching tempo.
            max(armLeadMsForDj(base.speed), host.preparationLeadMs(false)).coerceIn(ArmLeadMs, 30_000.0)
        } else if (abs(plan.outSpeed - 1f) > 0.0005f) ArmLeadMs
            else host.preparationLeadMs(custom != null).coerceIn(ArmLeadMs, 30_000.0)
        val rampMs = if (abs(plan.outSpeed - 1f) > 0.0005f) ceil(abs(plan.outSpeed - 1f) / RampStep) * plan.outBeatMs else 0.0
        if (testJump) {
            if (!stillCurrent(outgoing, item)) return
            val target = (firstMoveMs - armLeadMs - rampMs - TestRunUpMs).toLong().coerceAtLeast(0L)
            selfSeeking = true
            try {
                outgoing.seekTo(target)
            } finally {
                selfSeeking = false
            }
            if (!outgoing.playWhenReady) outgoing.play()
            android.util.Log.i(Tag, "test: jumped to ${clock(target.toDouble())}, the mix starts at ${clock(firstMoveMs)}")
        }
        if (custom != null) {
            if (outgoing.currentPosition > plan.outStartMs + CustomCatchUpMs) {
                report("Too close to the transition point to mix this one", quietWhileMixing = true)
                return
            }
        } else if (outgoing.currentPosition > firstMoveMs - MinArmLeadMs) {
            report("Tiempo insuficiente para CrossMix; intentando fundido", quietWhileMixing = true)
            handoffToFallback(outgoing, nextIndex, "insufficient_runway")
            return
        }
        val fmBoundary = outgoing to (firstMoveMs - armLeadMs).toLong().coerceAtLeast(0L)
        fmPlannedBoundary = fmBoundary
        try {
            if (rampMs > 0.0) {
                val reachedRamp = waitForOutgoing(outgoing, item, (firstMoveMs - armLeadMs - rampMs).coerceAtLeast(0.0))
                if (!reachedRamp) { lastUnresolvedReason = "wait_interrupted"; return }
                host.crossmixBlocker(hasCustomTransition = custom != null)?.let {
                    lastUnresolvedReason = "crossmix_blocked"
                    report(it, quietWhileMixing = true)
                    return
                }
                // only ramp ahead of time once any previous transition's outgoing player is gone, and stop an earlier relax job first if it's stil idling
                val prev = running?.takeIf { it.incoming === outgoing }
                if (prev == null || prev.released) {
                    if (prev != null) {
                        running = null
                        prev.jobs.forEach { it.cancel() }
                    }
                    report(
                        if (plan.outSpeed > 1f) "Bringing this song up to the next one's tempo…"
                        else "Matching this song to the next one's tempo…",
                        quietWhileMixing = true,
                    )
                    if (!rampOutgoing(outgoing, item, plan, base, firstMoveMs - armLeadMs)) {
                        lastUnresolvedReason = "ramp_aborted"
                        return
                    }
                }
            }
            if (samePair()) prepareAndStart(outgoing, item, nextIndex, plan, base, firstMoveMs, armLeadMs,
                hasCustom = custom != null, expectedNext = next, outgoingIndex = outgoingIndex)
        } finally {
            if (fmPlannedBoundary === fmBoundary) fmPlannedBoundary = null
            // called off at any point before the mix took this song over: it plays on at the listener's own speed
            if (running?.outgoing !== outgoing) restoreSpeed()
        }
    }

    /** brings the outgoing song smoothly to the next one's tempo in small steps a beat apart, finishing by untilMs */
    private suspend fun rampOutgoing(outgoing: ExoPlayer, item: MediaItem, plan: CrossmixPlan, base: PlaybackParameters, untilMs: Double): Boolean {
        val ramp = SpeedRamp(outgoing, base).also { speedRamp = it }
        val target = if (live) QoreSessionTempo.matched(plan.outSpeed, plan.inSpeed).outgoing else (base.speed * plan.outSpeed).coerceIn(0.5f, 2f)
        val beatsLeft = ((untilMs - outgoing.currentPosition) / plan.outBeatMs).toInt()
        val steps = min(ceil(abs(plan.outSpeed - 1f) / RampStep).toInt(), beatsLeft).coerceAtLeast(1)
        for (index in 0 until steps) {
            if (!stillCurrent(outgoing, item)) return false
            // the listener changed the speed themselves: theirs wins and this mix is off
            val heard = outgoing.playbackParameters.speed
            if (abs(heard - ramp.lastSet) > 0.0005f) {
                speedRamp = null
                // still at the listener's own speed after a step up was asked for: the phone refused it, so the mix is planned again without one
                if (abs(heard - base.speed) < 0.0005f && !trackSpeedRefused) {
                    trackSpeedRefused = true
                    report("This phone kept this song at its own speed: mixing without tempo changes from now on")
                    planningKey = null
                    schedule()
                }
                return false
            }
            val speed = if (index == steps - 1) target else base.speed + (target - base.speed) * (index + 1) / steps
            outgoing.playbackParameters = PlaybackParameters(if (live) QoreSessionTempo.absolute(speed) else speed, if (live) 1f else base.pitch)
            ramp.lastSet = speed
            if (index < steps - 1 && !waitForOutgoing(outgoing, item, outgoing.currentPosition + plan.outBeatMs)) return false
        }
        return true
    }

    /** a sped-up outgoing song back to the listener's own speed, unless they've chosen another since */
    private fun restoreSpeed() {
        val ramp = speedRamp ?: return
        speedRamp = null
        runCatching {
            if (abs(ramp.player.playbackParameters.speed - ramp.lastSet) < 0.0005f) ramp.player.playbackParameters = ramp.base
        }
    }

    private suspend fun prepareAndStart(
        outgoing: ExoPlayer,
        item: MediaItem,
        nextIndex: Int,
        plan: CrossmixPlan,
        base: PlaybackParameters,
        firstMoveMs: Double,
        armLeadMs: Double,
        hasCustom: Boolean = false,
        expectedNext: MediaItem,
        outgoingIndex: Int,
    ) {
        fun samePair() = if (live) stillDjPair(outgoing, item, outgoingIndex, expectedNext, nextIndex)
            else stillCurrent(outgoing, item)
        val reachedArm = waitForOutgoing(outgoing, item, (firstMoveMs - armLeadMs).coerceAtLeast(0.0))
        if (!reachedArm || !samePair()) { lastUnresolvedReason = if (!reachedArm) "wait_interrupted" else "pair_changed"; return }
        host.crossmixBlocker(hasCustomTransition = hasCustom)?.let {
            lastUnresolvedReason = "crossmix_blocked"
            report(it, quietWhileMixing = true)
            return
        }
        if (hasCustom) {
            if (outgoing.currentPosition > plan.outStartMs + CustomCatchUpMs) {
                report("Too close to the transition point to mix this one", quietWhileMixing = true)
                return
            }
        } else if (outgoing.currentPosition > firstMoveMs - MinArmLeadMs) {
            report("Tiempo insuficiente para CrossMix; intentando fundido", quietWhileMixing = true)
            handoffToFallback(outgoing, nextIndex, "insufficient_runway")
            return
        }
        report("Getting the next song ready for ${plan.displayLabel}…", quietWhileMixing = true)

        val outProcessor = host.processorFor(outgoing)
        if (live && outProcessor?.openingRenderedFor(sessionId) == true) openingDone = true
        if (outProcessor == null || !outProcessor.canRender) {
            report("Formato no compatible con CrossMix", quietWhileMixing = true)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "format_unsupported")
            return
        }
        outProcessor.mixerSettings = mixerSettings
        outProcessor.dynamicSessionMixer = live && !hasCustom

        // Re-fit pre-roll right before preparing incoming so it fits tightly without cutting into a running T1
        val prevForPreRoll = running?.takeIf { it.incoming === outgoing }
        val effectivePlan = if (hasCustom) {
            fitCustomPreRoll(
                plan = plan,
                currentPositionMs = outgoing.currentPosition,
                prevIncomingEndMs = prevForPreRoll?.let { it.plan.inMediaAt(it.plan.effectiveLengthBeats) },
            )
        } else {
            plan
        }
        val effectiveFirstMoveMs = effectivePlan.outMediaAt(min(effectivePlan.inStartBeat, 0f))

        // the incoming side starts on a delay with room to move both ways plus room for drift the delay will absorb when tempos are a hair apart
        val overlapMediaMs = (effectivePlan.effectiveLengthBeats + 8) * effectivePlan.outBeatMs
        val inRate = effectivePlan.inMediaPerBeat / effectivePlan.outBeatMs
        val drift = (inRate - effectivePlan.inSpeed / effectivePlan.outSpeed) * overlapMediaMs
        val initialDelayMs = (BaseDelayMs + max(0.0, drift)).coerceAtMost(400.0)

        val parameters = PlaybackParameters(if (live) QoreSessionTempo.absolute(QoreSessionTempo.matched(effectivePlan.outSpeed, effectivePlan.inSpeed).incoming)
            else (base.speed * effectivePlan.inSpeed).coerceIn(0.25f, 4f), if (live) 1f else base.pitch)
        val incoming = runCatching {
            if (!hasCustom && plannedSegmentStartMs != null) {
                host.createPerformanceIncoming(nextIndex, effectivePlan.inStartMs, parameters)
            } else host.createIncoming(nextIndex, effectivePlan.inStartMs, parameters)
        }.onFailure {
            if (live) android.util.Log.w(Tag, "DJ QORE: incoming deck creation rejected", it)
        }.getOrNull()
        if (incoming == null) {
            report("No se pudo preparar la siguiente pista para CrossMix", quietWhileMixing = true)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "deck_creation_failed")
            return
        }
        armed = incoming
        if (live && !hasCustom) planningLedger.mark(com.mochyy.mochymusic.crossmix.DjPairStage.ARMED, android.os.SystemClock.elapsedRealtime())
        val inProcessor = host.processorFor(incoming) ?: run {
            giveUp(incoming)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "no_processor")
            return
        }
        inProcessor.mixerSettings = mixerSettings
        inProcessor.dynamicSessionMixer = live && !hasCustom
        // armed before it has decoded a thing, a paused player still fills its audio buffer and that is the first audio heard on play, so it must already be the transition's and never a blip of the next song at full volume
        inProcessor.arm(script(effectivePlan, CrossmixRole.Incoming, effectivePlan.inStartMs.toDouble(), 0L))
        inProcessor.setBeatLockDelay(initialDelayMs)
        var observedError: PlaybackException? = null
        val errorListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { observedError = error }
        }
        incoming.addListener(errorListener)
        // Decide before touching the outgoing deck. A transient connection failure can
        // retry the same prepared player exactly once while there is still real runway.
        val goDeadline = if (hasCustom) effectivePlan.outStartMs + CustomCatchUpMs else effectiveFirstMoveMs - GoMarginMs
        var retried = false
        try {
            incoming.prepare()
            while (true) {
                val error = observedError ?: incoming.playerError
                if (!samePair()) {
                    giveUp(incoming)
                    lastUnresolvedReason = "pair_changed"
                    if (live) report("DJ QORE · cambió el par reservado", quietWhileMixing = true)
                    return
                }
                val tooLate = outgoing.currentPosition > goDeadline
                val runway = ((goDeadline - outgoing.currentPosition) /
                    outgoing.playbackParameters.speed.coerceAtLeast(0.25f)).toLong()
                if (error != null && AdaptiveCrossmixPolicy.shouldRetryLoad(
                        custom = hasCustom,
                        retryUsed = retried,
                        transientNetworkError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                        stillPlaying = outgoing.isPlaying,
                        wallRunwayMs = runway,
                    )) {
                    retried = true
                    observedError = null
                    report("CrossMix · reintentando carga de la siguiente pista", quietWhileMixing = true)
                    inProcessor.arm(script(effectivePlan, CrossmixRole.Incoming, effectivePlan.inStartMs.toDouble(), 0L))
                    inProcessor.setBeatLockDelay(initialDelayMs)
                    incoming.prepare()
                    // Let Media3 clear the previous error and dispatch the new preparation state.
                    delay(160)
                    continue
                }
                val readyPcm = incoming.playbackState == Player.STATE_READY && inProcessor.configured && !inProcessor.unsupported
                // READY just inside the DJ launch margin may still make the exact
                // overlap; never launch the stale rhythmic script after its cue.
                val missedLaunch = if (live && !hasCustom && readyPcm)
                    outgoing.currentPosition > effectiveFirstMoveMs - ArmOutBeforePlayMs
                else tooLate
                if (error != null || missedLaunch || inProcessor.unsupported) {
                    val failReason = when {
                        error != null -> "incoming_load_error"
                        inProcessor.unsupported -> "format_unsupported"
                        incoming.playbackState == Player.STATE_READY -> "incoming_missed_launch"
                        else -> "incoming_not_ready"
                    }
                    report(
                        when {
                            error != null -> "The next song failed to load: played through"
                            inProcessor.unsupported -> "Formato de la siguiente pista no compatible con CrossMix"
                            incoming.playbackState == Player.STATE_READY -> "The next song's audio didn't start in time: played through"
                            else -> "The next song didn't load in time: played through"
                        },
                        quietWhileMixing = true,
                    )
                    giveUp(incoming)
                    if (!hasCustom && stillCurrent(outgoing, item)) handoffToFallback(outgoing, nextIndex, failReason)
                    return
                }
                if (readyPcm) {
                    if (live && !hasCustom) planningLedger.deckReady(android.os.SystemClock.elapsedRealtime())
                    break
                }
                // A paused transition need not poll at playback cadence.
                delay(if (outgoing.isPlaying) 40L else 250L)
            }
        } finally {
            // Cancellation may already have discarded the deck; avoid touching a released player.
            if (armed === incoming) incoming.removeListener(errorListener)
        }

        // A paused deck may lose READY or its audio format before the scheduled hand-over.
        // Do not touch the outgoing effect or promote an unready automatic transition.
        fun automaticLaunchBlocker() = if (hasCustom && !live) null else AdaptiveCrossmixPolicy.launchBlocker(
            ready = incoming.playbackState == Player.STATE_READY,
            hasError = incoming.playerError != null,
            audioReady = inProcessor.configured && !inProcessor.canBypass(),
            audioSupported = !inProcessor.unsupported && outProcessor.canRender,
        )

        // both sides must be able to render the transition, or neither is touched
        if (inProcessor.unsupported) {
            report("Formato de la siguiente pista no compatible con CrossMix", quietWhileMixing = true)
            giveUp(incoming)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "format_unsupported")
            return
        }
        android.util.Log.i(Tag, "next song ready: ${inProcessor.format}, this song ${outProcessor.format}")
        // some phones (mediatek ones seen) quietly keep the track at its own speed; a mix timed for the stretched song then drifts off the beat and sounds like a plain fade
        val gotSpeed = incoming.playbackParameters.speed
        if (abs(gotSpeed - parameters.speed) > SpeedRefusedTolerance) {
            giveUp(incoming)
            // planned again once, without a stretch; a phone that still won't play it as asked just plays this one through
            if (trackSpeedRefused) {
                report("El dispositivo no puede sincronizar esta velocidad", quietWhileMixing = true)
                if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "speed_refused")
                return
            }
            trackSpeedRefused = true
            report("This phone kept the next song at ${"%.3f".format(gotSpeed)}x instead of ${"%.3f".format(parameters.speed)}x: mixing without tempo changes from now on")
            planningKey = null
            schedule()
            return
        }

        // wait until close to launch and actively playing before touching the processor or handing off a previous transition, which keeps it undisturbed up to the exact boundary
        fun playAtMs() = if (live) computeDjPlayAtMs(effectivePlan, initialDelayMs, startLatencyMs,
            outgoing.playbackParameters.speed, parameters.speed, outProcessor.currentDelayMs)
        else computePlayAtMs(effectivePlan, initialDelayMs, startLatencyMs, base.speed, outProcessor.currentDelayMs)
        val estimatedPlayAt = playAtMs()
        if (!waitForOutgoing(outgoing, item, estimatedPlayAt - ArmOutBeforePlayMs, requirePlaying = true) || !samePair()) {
            lastUnresolvedReason = "wait_interrupted"
            return giveUp(incoming)
        }
        automaticLaunchBlocker()?.let { blocker ->
            report("CrossMix · ${blocker.reason}; intentando fundido", quietWhileMixing = true)
            giveUp(incoming)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "launch_${blocker.name.lowercase()}")
            return
        }

        val prevSession = running?.takeIf { it.incoming === outgoing }
        val preserveChainDsp = prevSession != null
        if (prevSession != null) {
            handoffRunningForNext(prevSession, outgoing, effectivePlan, base)
        } else if (abs(effectivePlan.outSpeed - 1f) > 0.0005f) {
            val targetSpeed = if (live) QoreSessionTempo.matched(effectivePlan.outSpeed, effectivePlan.inSpeed).outgoing else (base.speed * effectivePlan.outSpeed).coerceIn(0.5f, 2f)
            if (abs(outgoing.playbackParameters.speed - targetSpeed) > 0.0005f) {
                outgoing.playbackParameters = PlaybackParameters(if (live) QoreSessionTempo.absolute(targetSpeed) else targetSpeed, if (live) 1f else base.pitch)
            }
        }

        val calNanos = if (outgoing.isPlaying) System.nanoTime() else 0L
        outProcessor.arm(
            script(effectivePlan, CrossmixRole.Outgoing, outgoing.currentPosition.toDouble(), calNanos),
            preserveDelayAndHistory = preserveChainDsp,
        )

        // start the next player early by its start latency and by the delay it begins with, compensated for any residual outgoing delay
        val playAt = playAtMs()
        if (!waitForOutgoing(outgoing, item, playAt, precise = true, requirePlaying = true) || !samePair()) {
            // the song changed in the last moment: put everything back
            outProcessor.clear()
            lastUnresolvedReason = "wait_interrupted"
            return giveUp(incoming)
        }

        // READY may change during the final short wait too. Undo our outgoing script
        // before the fallback can take ownership; never promote a deck in BUFFERING.
        automaticLaunchBlocker()?.let { blocker ->
            outProcessor.clear()
            report("CrossMix · ${blocker.reason}; intentando fundido", quietWhileMixing = true)
            giveUp(incoming)
            if (!hasCustom && (!live || samePair())) handoffToFallback(outgoing, nextIndex, "launch_${blocker.name.lowercase()}")
            return
        }

        // If a custom transition arrived slightly after playAt (e.g. tight buffer load), trim initial delay instead of re-seeking
        val lateMs = outgoing.currentPosition - playAt
        if (hasCustom && lateMs > 5.0) {
            inProcessor.setBeatLockDelay((initialDelayMs - lateMs).coerceAtLeast(0.0))
        }

        if (live) {
            // Keep the old deck in control until B actually starts. A newly armed
            // READY deck can return to BUFFERING on play; the promoted pair listener
            // would otherwise pause A before B can supply any audio.
            incoming.play()
            val started = withTimeoutOrNull(700L) {
                while (samePair() && outgoing.isPlaying && incoming.playerError == null &&
                    !incoming.isPlaying) delay(20)
                samePair() && outgoing.isPlaying && incoming.isPlaying &&
                    incoming.playbackState == Player.STATE_READY && incoming.playerError == null
            } == true
            if (!started) {
                outProcessor.clear()
                giveUp(incoming)
                report("DJ QORE · entrada sin reproducción; conservando pista actual", quietWhileMixing = true)
                if (!hasCustom && samePair()) handoffToFallback(outgoing, nextIndex, "incoming_no_play")
                return
            }
        }
        armed = null
        plannedSegmentStartMs = null
        plannedFirstMoveMs = null
        val settings = host.settings()
        val session = Running(
            effectivePlan, outgoing, incoming, outProcessor, inProcessor, base, automatic = !hasCustom,
            performance = !hasCustom && settings.profile == CrossmixProfile.Performance,
            rotate = !hasCustom && settings.style == null && settings.profile != CrossmixProfile.Original,
            djOwned = live,
        )
        if (session.performance && live) {
            immediate = false
            session.pair = DjTransitionPlan(
                "$sessionId:${item.mediaId}@${outgoing.currentMediaItemIndex}→${incoming.currentMediaItem?.mediaId}@$nextIndex",
                ++epoch, effectivePlan.variation, effectivePlan.style, MergeFxFamily.of(effectivePlan.style),
                effectivePlan.beatMatched, effectivePlan.measuredOutBpm, effectivePlan.measuredInBpm,
                effectivePlan.targetPeakTempo, effectivePlan.fallbackReason,
            ).also(brain::armPlan)
            fxEligibleCount++
            fxArmedCount++
            if (outProcessor.renderedDropId != null || session.plan.energy >= .38f) dropEligibleCount++
            sinceDrop++
        }
        if (live && !hasCustom) planningLedger.completed()
        running = session
        // the mix owns the outgoing song now: it goes when the mix is over, at whatever speed it had
        speedRamp = null
        planningJob = null
        planningKey = null

        host.promote(incoming, outgoing)
        if (session.performance) host.onPerformanceStart(incoming)
        else host.onLyraHandoffStart(incoming)
        if (!session.djOwned) incoming.play()
        host.onMixingChanged(true)
        report("Mixing · ${effectivePlan.displayLabel}")
        session.lastSetSpeed = incoming.playbackParameters.speed
        session.lastSetOutSpeed = outgoing.playbackParameters.speed
        plannedPair = null

        session.jobs += scope.launch { lockBeat(session) }
        session.jobs += scope.launch { releaseOutgoingWhenDone(session) }
        // Immediately look ahead for the next track so short chained transitions (T1 -> T2 -> T3) prepare in time
        schedule()
    }

    private fun handoffRunningForNext(
        prev: Running,
        nextOutgoing: ExoPlayer,
        nextPlan: CrossmixPlan,
        base: PlaybackParameters,
    ) {
        running = null
        prev.jobs.forEach { it.cancel() }
        if (!prev.released) {
            prev.released = true
            prev.outProcessor.fadeOutNow()
            retireOutgoing(prev.outgoing)
        }
        val targetSpeed = if (live) QoreSessionTempo.absolute(QoreSessionTempo.matched(nextPlan.outSpeed, nextPlan.inSpeed).outgoing)
            else (base.speed * nextPlan.outSpeed).coerceIn(0.5f, 2f)
        if (abs(nextOutgoing.playbackParameters.speed - targetSpeed) > 0.0005f ||
            abs(nextOutgoing.playbackParameters.pitch - base.pitch) > 0.0005f
        ) {
            nextOutgoing.playbackParameters = PlaybackParameters(targetSpeed, if (live) 1f else base.pitch)
        }
    }

    private fun retireOutgoing(player: ExoPlayer) {
        retiringPlayers += player
        var jobRef: Job? = null
        val job = scope.launch {
            try {
                delay(90)
            } finally {
                if (retiringPlayers.remove(player)) {
                    runCatching { host.release(player) }
                }
                jobRef?.let { retiringJobs -= it }
            }
        }
        jobRef = job
        retiringJobs += job
    }

    private fun giveUp(incoming: ExoPlayer) {
        if (armed !== incoming) return // an earlier cancellation already released it
        armed = null
        host.processorFor(incoming)?.clear()
        host.discard(incoming)
    }

    // keeps the next song's beat on the outgoing one while they overlap, reads both positions a few times a second and moves the incoming delay by the median error, the first readings come while its still silent
    private suspend fun lockBeat(session: Running) {
        val plan = session.plan
        val errors = ArrayList<Double>()
        var firstCorrection = true
        // the first reading should land inside the silent run-up, where the renderer may still jump the delay into place
        delay(100)
        while (scope.isActive && running === session) {
            val outgoing = session.outgoing
            val incoming = session.incoming
            if (session.released) break
            var fastLock = firstCorrection
            if (outgoing.isPlaying && incoming.isPlaying) {
                val outHeard = outgoing.currentPosition - session.outProcessor.currentDelayMs
                val inPos = incoming.currentPosition
                val beat = ((outHeard - plan.outStartMs) / plan.outBeatMs).toFloat()
                if (beat > plan.effectiveLengthBeats + 2f) break
                fastLock = firstCorrection || beat < 0f
                val expected = plan.inMediaAt(beat)
                val heard = inPos - session.inProcessor.currentDelayMs
                errors += heard - expected
                val window = if (fastLock) 3 else 5
                if (errors.size >= window) {
                    val median = errors.sorted()[errors.size / 2]
                    errors.clear()
                    if (abs(median) < 600.0) {
                        if (firstCorrection) {
                            // a positive error means it was heard early: next time, start it later
                            startLatencyMs = (startLatencyMs - median * 0.5).coerceIn(20.0, 250.0)
                            host.onStartLatencyLearned(startLatencyMs)
                            firstCorrection = false
                        }
                        if (abs(median) > 2.0) {
                            session.inProcessor.setBeatLockDelay(session.inProcessor.currentDelayMs + median)
                        }
                    }
                }
            } else {
                errors.clear()
            }
            delay(if (fastLock) FastLockIntervalMs else LockIntervalMs)
        }
        // the overlap is over: ease the delay away (slowly enough to be inaudible), then the tempo
        session.inProcessor.setBeatLockDelay(0.0)
        relaxTempo(session)
    }

    /** back to the listener's own tempo in steps too small to hear, once the renderer is idle */
    private suspend fun relaxTempo(session: Running) {
        val incoming = session.incoming
        // the renderer goes idle once its delay has eased back to nothing and can't take longer than this, but if it does step it out rather than hold up evry later transition
        val deadline = System.currentTimeMillis() + 90_000L
        while (scope.isActive && !session.inProcessor.idle) {
            if (incoming.currentMediaItemIndex == C.INDEX_UNSET) return
            if (System.currentTimeMillis() > deadline) {
                session.inProcessor.finish()
                delay(1_000)
                break
            }
            delay(500)
        }
        while (scope.isActive) {
            val current = incoming.playbackParameters
            val base = session.base
            // the listener changed the speed themselves: theirs wins
            if (abs(current.speed - session.lastSetSpeed) > 0.0005f) break
            val gap = base.speed - current.speed
            if (abs(gap) < 0.0005f) {
                if (current.speed != base.speed || current.pitch != base.pitch) incoming.playbackParameters = base
                break
            }
            val step = gap.coerceIn(-SpeedStep, SpeedStep)
            val nextSpeed = current.speed + step
            incoming.playbackParameters = PlaybackParameters(if (session.djOwned) QoreSessionTempo.absolute(nextSpeed) else nextSpeed, base.pitch)
            session.lastSetSpeed = nextSpeed
            // two bars between steps
            delay((8 * session.plan.inMediaPerBeat / max(0.25f, nextSpeed)).toLong().coerceIn(1_000L, 8_000L))
        }
        session.tempoSettled = true
        finishSession(session)
    }

    private fun followPerformance(session: Running) {
        val plan = session.plan
        val a = session.outgoing
        val b = session.incoming
        val fx = session.outProcessor
        val beat = ((a.currentPosition - fx.currentDelayMs - plan.outStartMs) / plan.outBeatMs).toFloat()
        val phase = when {
            beat < 0 -> DjSessionPhase.ARMED
            beat >= plan.effectiveLengthBeats -> DjSessionPhase.TAIL
            beat >= plan.effectiveSwapBeat -> DjSessionPhase.DROP
            beat >= plan.effectiveSwapBeat - 2f -> DjSessionPhase.RELEASE
            else -> DjSessionPhase.BUILD
        }
        brain.transitionTo(phase)
        if (!session.tempoRefused && !session.tempoModeChanged && plan.targetPeakTempo > 1f && a.isPlaying && b.isPlaying &&
            abs(b.playbackParameters.speed - session.lastSetSpeed) < SpeedRefusedTolerance &&
            abs(a.playbackParameters.speed - session.lastSetOutSpeed) < SpeedRefusedTolerance) {
            val target = QoreSessionTempo.matched(plan.outSpeed, plan.inSpeed, plan.tempoFactorAt(beat), plan.targetPeakTempo)
            if (abs(target.incoming - session.lastSetSpeed) > .0005f || abs(target.outgoing - session.lastSetOutSpeed) > .0005f) {
                a.playbackParameters = PlaybackParameters(target.outgoing, 1f)
                b.playbackParameters = PlaybackParameters(target.incoming, 1f)
                session.lastSetOutSpeed = target.outgoing
                session.lastSetSpeed = target.incoming
                if (abs(a.playbackParameters.speed - target.outgoing) > SpeedRefusedTolerance ||
                    abs(b.playbackParameters.speed - target.incoming) > SpeedRefusedTolerance) {
                    val normal = QoreSessionTempo.matched(plan.outSpeed, plan.inSpeed)
                    a.playbackParameters = PlaybackParameters(normal.outgoing, 1f)
                    b.playbackParameters = PlaybackParameters(normal.incoming, 1f)
                    session.lastSetOutSpeed = normal.outgoing
                    session.lastSetSpeed = normal.incoming
                    session.tempoRefused = true
                    brain.transitionTo(phase, "Tempo refused")
                }
            }
        }
        if (a.isPlaying && a.volume > 0f && b.isPlaying && b.volume > 0f)
            session.peakAccepted = maxOf(session.peakAccepted, a.playbackParameters.speed, b.playbackParameters.speed)
        if (!session.dropRecorded && fx.renderedDropId != null && fx.dropPeak > .001f && a.isPlaying && a.volume > 0f &&
            beat >= plan.effectiveSwapBeat) {
            session.dropRecorded = true
            dropAudibleCount++
            fx.renderedDropId?.let(::rememberDrop)
            sinceDrop = 0
            dropIndex++
        }
        if (phase == DjSessionPhase.TAIL || beat.toInt() != lastBeat) {
            lastBeat = beat.toInt()
            lastEvidence = "A/B ${a.playbackParameters.speed}/${b.playbackParameters.speed} × peak B ${session.peakAccepted} " +
                "beat $beat wet ${fx.renderedWet} drums ${fx.renderedBeatPlayer} drop ${fx.renderedDropId} " +
                "RMS ${fx.dropRms} peak ${fx.dropPeak}"
        }
    }

    private suspend fun releaseOutgoingWhenDone(session: Running) {
        val plan = session.plan
        val outgoing = session.outgoing
        var bufferingSince: Long? = null
        while (scope.isActive && running === session && !session.released) {
            val incoming = session.incoming
            val now = android.os.SystemClock.elapsedRealtime()
            val activelyBuffering = incoming.playWhenReady && incoming.playbackState == Player.STATE_BUFFERING
            bufferingSince = if (activelyBuffering) bufferingSince ?: now else null
            if (host.currentPlayer === incoming && AdaptiveCrossmixPolicy.shouldExitStalledOverlap(
                    automatic = session.automatic,
                    hasError = incoming.playerError != null,
                    bufferingMs = bufferingSince?.let { now - it } ?: 0L,
                )) {
                // Promotion already happened; ordinary MusicService playback recovery owns this
                // track now. Just release the old deck and clear the stalled mix's PCM script.
                abortRunning("recuperación de la transición", recoveringPlayback = true)
                return
            }
            // READY and pre-rendered PCM alone do not imply playback. Require actual
            // movement into the effect window on an unmuted, playing deck.
            if (session.pair != null) {
                followPerformance(session)
                if (!session.overlapObserved && outgoing.isPlaying && incoming.isPlaying &&
                    outgoing.volume > 0f && incoming.volume > 0f &&
                    outgoing.currentPosition < outgoing.duration &&
                    outgoing.currentPosition >= plan.outStartMs &&
                    outgoing.currentPosition <= plan.outMediaAt(plan.effectiveLengthBeats) &&
                    session.outProcessor.firstDryOverlapBeat.isFinite() &&
                    session.inProcessor.firstDryOverlapBeat.isFinite() &&
                    outgoing.currentPosition >= plan.outMediaAt(session.outProcessor.firstDryOverlapBeat) &&
                    incoming.currentPosition >= plan.inMediaAt(session.inProcessor.firstDryOverlapBeat)) {
                    session.overlapObserved = true
                    recordHistory("overlap:both_pcm")
                }
            }
            if ((session.rotate || session.pair != null) && !session.recorded &&
                (if (session.pair != null) {
                    fun evidence(fx: CrossmixTransitionAudioProcessor): Boolean = fx.firstEffectBeat.isFinite() &&
                        (fx.renderedEffect || fx.layerTelemetry().let {
                            it.wet.peak > .001f || it.beat.peak > .001f || it.drop.peak > .001f
                        })
                    (outgoing.isPlaying && outgoing.volume > 0f && evidence(session.outProcessor) &&
                        outgoing.currentPosition - session.outProcessor.currentDelayMs >= plan.outMediaAt(session.outProcessor.firstEffectBeat)) ||
                        (incoming.isPlaying && incoming.volume > 0f && evidence(session.inProcessor) &&
                            incoming.currentPosition - session.inProcessor.currentDelayMs >= plan.inMediaAt(session.inProcessor.firstEffectBeat))
                } else ((outgoing.isPlaying && outgoing.volume > 0f &&
                    outgoing.currentPosition - session.outProcessor.currentDelayMs >= plan.outMediaAt(session.outProcessor.firstEffectBeat)) ||
                 (incoming.isPlaying && incoming.volume > 0f &&
                    incoming.currentPosition - session.inProcessor.currentDelayMs >= plan.inMediaAt(session.inProcessor.firstEffectBeat))))) {
                if (session.rotate) rotation.record(plan.style)
                if (session.pair != null) {
                    fxAudibleCount++
                    trackCreativeCount = (trackCreativeCount + 1).coerceAtMost(com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.MaxCreativePerTrack)
                }
                session.pair?.let { brain.markAudibleFxRendered(it.pairId, it.transportEpoch, plan.energy) }
                session.recorded = true
            }
            val ended = outgoing.playbackState == Player.STATE_ENDED ||
                outgoing.playbackState == Player.STATE_IDLE ||
                (!outgoing.playWhenReady && outgoing.currentPosition >= plan.outStartMs + plan.effectiveLengthBeats * plan.outBeatMs)
            if (ended || outgoing.currentPosition >= plan.outReleaseMs) break
            delay(200)
        }
        if (session.released) return
        if (session.pair != null) {
            brain.transitionTo(DjSessionPhase.SETTLE)
            if (session.recorded) lastPair = pairSnapshot(session)
            val matched = if (session.tempoModeChanged) session.base.speed
                else QoreSessionTempo.matched(plan.outSpeed, plan.inSpeed).incoming
            if (abs(session.lastSetSpeed - matched) > .0005f &&
                abs(session.incoming.playbackParameters.speed - session.lastSetSpeed) < SpeedRefusedTolerance) {
                session.incoming.playbackParameters = PlaybackParameters(matched, if (session.djOwned) 1f else session.base.pitch)
                session.lastSetSpeed = matched
            }
        }
        session.outProcessor.fadeOutNow()
        delay(90)
        if (session.released) return
        session.released = true
        if (session.djOwned) planningLedger.markRelease()
        if (live && running === session) updateSessionBase(session.incoming)
        host.release(outgoing)
        if (running === session) {
            host.onMixingChanged(false)
            letIncomingThrough(session)
            if (session.performance) {
                val incoming = session.incoming
                // Use the playing media clock, excluding the inaudible tempo ramp.
                val endMs = plan.inMediaAt(plan.effectiveLengthBeats)
                var stalledAt: Long? = null
                while (running === session && host.currentPlayer === incoming &&
                    incoming.playerError == null && incoming.playbackState != Player.STATE_ENDED &&
                    incoming.playbackState != Player.STATE_IDLE &&
                    incoming.currentPosition - session.inProcessor.currentDelayMs < endMs) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    stalledAt = if (incoming.playWhenReady && incoming.playbackState == Player.STATE_BUFFERING)
                        stalledAt ?: now else null
                    if (AdaptiveCrossmixPolicy.shouldExitStalledOverlap(true, false, stalledAt?.let { now - it } ?: 0L)) {
                        abortRunning("recuperación de la entrada", recoveringPlayback = true)
                        return
                    }
                    delay(if (incoming.isPlaying) 50L else 250L)
                }
                if (running !== session) return
                session.awaitingEffects = false
                if (host.currentPlayer === incoming && incoming.playerError == null &&
                    incoming.playbackState == Player.STATE_READY) host.onPerformanceHandoff(incoming)
            } else {
                if (host.currentPlayer === session.incoming && session.incoming.playerError == null &&
                    session.incoming.playbackState == Player.STATE_READY) host.onLyraHandoffRelease(session.incoming)
            }
            report(if (session.djOwned && !session.overlapObserved && session.pair != null)
                "DJ QORE · transición sin evidencia PCM de ambos decks"
            else "Mixed with ${plan.displayLabel}")
            finishSession(session)
            // Even while relaxTempo eases speed/delay back, allow planning the next track now
            if (running === session) schedule()
        }
    }

    // the old song is gone now, so a next song still held silent by its renderer (a clock that never lined up) plays on plainly instead of staying mute until a seek
    private fun letIncomingThrough(session: Running) {
        val processor = session.inProcessor
        val beat = processor.currentBeat
        if (processor.idle || (!beat.isNaN() && beat >= session.plan.effectiveSwapBeat)) return
        android.util.Log.w(Tag, "the next song was still held silent at beat $beat when the old one ended, letting it through")
        processor.finish()
    }

    /** a session is over once the outgoing player is gone and the tempo is the listener's again */
    private fun finishSession(session: Running) {
        if (running !== session) return
        if (!session.released || session.awaitingEffects || !session.tempoSettled) return
        running = null
        if (session.pair != null) brain.transitionTo(DjSessionPhase.READY)
        if (planningJob == null) userBaseParameters = null
        // the incoming song is the current one now; plan its own hand-over
        schedule()
    }

    private fun abortRunning(reason: String, recoveringPlayback: Boolean = false) {
        val session = running ?: return
        if (session.pair != null) brain.transitionTo(
            if (recoveringPlayback) DjSessionPhase.RECOVER else DjSessionPhase.CANCEL, reason)
        report("Mix stopped early ($reason)")
        running = null
        cancelPending(clearCurrentProcessor = false)
        session.jobs.forEach { it.cancel() }
        host.onMixingChanged(false)
        if (recoveringPlayback) session.inProcessor.clear() else session.inProcessor.finish()
        if (!session.released) {
            session.outProcessor.fadeOutNow()
            session.released = true
            retireOutgoing(session.outgoing)
        }
        // whatever plays next plays at the listener's own tempo
        val current = session.incoming.playbackParameters
        if ((!recoveringPlayback || abs(current.speed - session.lastSetSpeed) < 0.0005f) &&
            (current.speed != session.base.speed || current.pitch != session.base.pitch)) {
            session.incoming.playbackParameters = session.base
        }
        userBaseParameters = null
        // Leave network/provider retry and queue continuity to the ordinary current-player
        // events after a promoted deck stalls; don't immediately plan another transition.
        if (!recoveringPlayback) scope.launch { delay(150); schedule() }
    }

    private fun script(plan: CrossmixPlan, role: CrossmixRole, calibrationMs: Double, calibrationNanos: Long) =
        renderScript(
            plan = plan,
            role = role,
            calibrationMs = calibrationMs,
            calibrationNanos = calibrationNanos,
            live = live,
            sinceDrop = sinceDrop,
            dropIndex = dropIndex,
            speechBusy = live && host.speechAudible(),
            intensity = intensity,
            contextualDrop = true,
            recentDropIds = recentDropIds.toList(),
            sessionSeed = sessionId.toInt(),
            sessionBaseEnabled = live,
            protectCreativeSpeech = live,
        )

    private fun stillCurrent(player: ExoPlayer, item: MediaItem): Boolean =
        host.currentPlayer === player && player.currentMediaItem?.mediaId == item.mediaId

    private fun stillDjPair(player: ExoPlayer, item: MediaItem, outgoingIndex: Int,
                            next: MediaItem, nextIndex: Int): Boolean {
        if (!stillCurrent(player, item) || player.currentMediaItemIndex != outgoingIndex ||
            host.nextIndex() != nextIndex || nextIndex !in 0 until player.mediaItemCount) return false
        val current = player.currentMediaItem ?: return false
        val queued = player.getMediaItemAt(nextIndex)
        fun sameSource(a: MediaItem, b: MediaItem): Boolean =
            a.mediaId == b.mediaId && analyses.rhythmSourceKey(a) == analyses.rhythmSourceKey(b)
        return sameSource(current, item) && sameSource(queued, next)
    }

    // waits until the outgoing song reaches the target on its own clock so pauses just wait longer, false if the song changed meanwhile, precise polls the last stretch every couple of ms
    private suspend fun waitForOutgoing(
        player: ExoPlayer,
        item: MediaItem,
        targetMs: Double,
        precise: Boolean = false,
        requirePlaying: Boolean = false,
    ): Boolean {
        while (scope.isActive) {
            if (!stillCurrent(player, item)) return false
            val remaining = targetMs - player.currentPosition
            if (remaining <= 0 && (!requirePlaying || player.isPlaying)) return true
            if (!player.isPlaying) {
                // sleep until playback resumes or changes instead of polling the main thread while paused
                wakeSignal.first()
                continue
            }
            val speed = player.playbackParameters.speed.coerceAtLeast(0.25f)
            val wall = remaining / speed
            if (wall > 3_000) {
                withTimeoutOrNull((wall - 2_000).toLong().coerceAtMost(30_000L)) { wakeSignal.first() }
            } else {
                delay(
                    when {
                        wall > 120 -> (wall / 3).toLong().coerceAtLeast(10L)
                        precise -> 2L
                        else -> wall.toLong().coerceAtLeast(1L)
                    },
                )
            }
        }
        return false
    }

    internal companion object {
        data class SessionPhrase(val anchorMs: Long, val beatMs: Double, val pulses: Int, val endMs: Long,
                                 val energy: Float, val chill: Boolean)

        fun sessionPhrase(analysis: TrackAnalysis?, playheadMs: Long, pcmMs: Long, previousEndMs: Long,
                          durationMs: Long, boundaryMs: Long?): SessionPhrase? {
            if (analysis?.isBeatReliable != true) return null
            val earliest = maxOf(playheadMs + 250L, pcmMs + 120L, previousEndMs)
            val grid = analysis.localGrid(earliest) ?: return null
            val phase = grid.snap(earliest)
            val anchor = if (phase >= earliest) phase else (phase + grid.periodMs).toLong()
            val beats = analysis.beatsMs
            val coveredEnd = minOf(analysis.analyzedMs, beats.last())
            val pulses = listOf(32, 16, 8).firstOrNull {
                val end = anchor + grid.periodMs * it
                end <= coveredEnd && QoreSessionTempo.eligibleSessionPhrase(playheadMs, durationMs, anchor,
                    grid.periodMs.toFloat(), it, boundaryMs)
            } ?: return null
            val end = (anchor + grid.periodMs * pulses).toLong()
            val window = end - anchor
            val energy = analysis.energyAround(anchor + window / 2L, window)
            val startSec = (anchor / 1_000L).toInt()
            val endSec = ((end - 1) / 1_000L).toInt()
            val vocal = if (startSec >= 0 && endSec in analysis.vocal.indices) {
                var sum = 0f
                for (sec in startSec..endSec) sum += analysis.vocal[sec]
                sum / (endSec - startSec + 1)
            } else .5f
            return SessionPhrase(anchor, grid.periodMs, pulses, end, energy, chill = vocal > .35f || energy < .45f)
        }

        fun renderScript(
            plan: CrossmixPlan,
            role: CrossmixRole,
            calibrationMs: Double,
            calibrationNanos: Long,
            live: Boolean,
            sinceDrop: Int,
            dropIndex: Int,
            speechBusy: Boolean,
            intensity: Float = 1f,
            contextualDrop: Boolean = false,
            recentDropIds: Collection<String> = emptyList(),
            sessionSeed: Int = 0,
            sessionBaseEnabled: Boolean = false,
            protectCreativeSpeech: Boolean = false,
        ): CrossmixTransitionAudioProcessor.Script {
            val allowDrop = if (contextualDrop) {
                CrossmixDjDrops.shouldTriggerContextual(
                    transitionsSinceLastDrop = sinceDrop + 1,
                    energyDelta = (plan.energy - 0.55f).coerceAtLeast(0f),
                    // The PCM route ducks the entire two-deck mix during the DJ clock.
                    // Context selects quieter one-shots in vocals instead of removing a bus.
                    vocalActive = false,
                    clockSpeechActive = false,
                    isSessionOpening = false,
                )
            } else {
                CrossmixDjDrops.shouldTrigger(sinceDrop + 1, plan.vocalSafe && plan.beatMatched, speechBusy, false)
            }
            val vocalBusy = plan.vocalSafe && plan.beatMatched
            val softDrop = vocalBusy || plan.energy < .45f
            val calmBlocked = protectCreativeSpeech && plan.energy < com.mochyy.mochymusic.crossmix.QoreLiveWindowPolicy.RelaxedEnergyMin
            return CrossmixTransitionAudioProcessor.Script(
                role = role,
                performanceMode = live && plan.mixIt == null,
                energy = plan.energy,
                vocalSafe = plan.vocalSafe,
                beatMatched = plan.beatMatched,
                dropPresetId = if (live && role == CrossmixRole.Outgoing && plan.mixIt == null && allowDrop &&
                    !speechBusy && !calmBlocked)
                    CrossmixDjDrops.selectWeightedPreset(null, recentDropIds, plan.energy, vocalBusy).id else null,
                dropGain = if (softDrop) .65f else 1f,
                voicePresence = if (vocalBusy) "present" else "unknown",
                djIntensity = intensity,
                sessionBaseEnabled = sessionBaseEnabled,
                style = plan.style,
                variation = plan.variation,
                lengthBeats = plan.effectiveLengthBeats,
                anchorMs = if (role == CrossmixRole.Outgoing) plan.outStartMs.toDouble() else plan.inMediaAt(0f),
                mediaPerBeatMs = if (role == CrossmixRole.Outgoing) plan.outBeatMs else plan.inMediaPerBeat,
                musicalBeatMs = if (role == CrossmixRole.Outgoing) plan.outBeatMs else plan.inMediaPerBeat,
                endBeat = if (role == CrossmixRole.Outgoing) plan.effectiveLengthBeats + plan.effectiveTailBeats + 2f else plan.inSettledBeat,
                calibrationMs = calibrationMs,
                calibrationNanos = calibrationNanos,
                yieldAmount = plan.yieldAmount,
                swapBeat = plan.effectiveSwapBeat,
                mixIt = plan.mixIt,
            )
        }

        const val Tag = "Crossmix"
        private const val RhythmRetryDelayMs = 3_000L
        const val MinTrackMs = 45_000L
        /** the next song is prepared this far ahead of its first move */
        const val ArmLeadMs = 9_000.0
        /** too close to plan properly: let this one play through */
        const val MinArmLeadMs = 2_500.0
        /** reserve before outStartMs so custom transitions never stall in analysis and miss preparing incoming */
        const val CustomAnalysisReserveMs = 4_500L
        /** minimum headroom before custom pre-roll so shrinking pre-roll fits ahead of currentPosition */
        const val CustomPreRollHeadroomMs = 600.0
        /** custom transition catch-up window after outStartMs if buffering finishes slightly late */
        const val CustomCatchUpMs = 450.0
        /** arm outProcessor just before playAt so a prior transition T1 stays untouched and pauses never skew calibration */
        const val ArmOutBeforePlayMs = 220.0
        /** pre-analyze the track after next when a chained custom transition starts within this span */
        const val ChainedPreAnalyzeWindowMs = 20_000L
        /** the next song must be ready by this long before anything happens, or it's called off */
        const val GoMarginMs = 1_200.0
        /** the next song starts this far early and is delayed back: the room the lock has to pull it later or earlier */
        const val BaseDelayMs = 60.0
        const val DefaultStartLatencyMs = 70.0
        const val FastLockIntervalMs = 50L
        const val LockIntervalMs = 100L
        const val SpeedStep = 0.004f
        /** how much the outgoing song speeds up per beat on its way to a faster next song */
        const val RampStep = 0.005f
        /** a speed this far off the one asked for means the phone didn't take it */
        const val SpeedRefusedTolerance = 0.002f
        /** this little silence at a track boundary or less: the two run into each other */
        const val SeamlessMs = 400L
        /** the test jump lands this long before the next song is prepared */
        const val TestRunUpMs = 4_000.0

        // shrinks a custom transition's silent pre roll so it never starts behind the current position or cuts into a running previous transition's blend window
        fun fitCustomPreRoll(
            plan: CrossmixPlan,
            currentPositionMs: Long,
            prevIncomingEndMs: Double?,
        ): CrossmixPlan {
            val minStartFromPos = currentPositionMs.toDouble() + CustomPreRollHeadroomMs
            val earliest = if (prevIncomingEndMs != null) max(minStartFromPos, prevIncomingEndMs) else minStartFromPos
            val availPreRollMs = (plan.outStartMs.toDouble() - earliest).coerceAtLeast(0.0)
            val maxPreRollBeats = (availPreRollMs / plan.outBeatMs).toFloat()
            return plan.withMaxPreRollBeats(maxPreRollBeats)
        }

        internal fun armLeadMsForDj(baseSpeed: Float): Double =
            (18_000.0 * QoreSessionTempo.absolute(baseSpeed)).coerceAtMost(30_000.0)

        internal fun computeDjPlayAtMs(plan: CrossmixPlan, delayMs: Double, startLatencyMs: Double,
                                       outgoingSpeed: Float, incomingSpeed: Float, outgoingDelayMs: Double): Double =
            plan.outMediaAt(plan.inStartBeat) + outgoingDelayMs -
                delayMs * outgoingSpeed / incomingSpeed.coerceAtLeast(.25f) - startLatencyMs * outgoingSpeed

        /** Outgoing media position at which the incoming player calls play(). */
        fun computePlayAtMs(
            plan: CrossmixPlan,
            initialDelayMs: Double,
            startLatencyMs: Double,
            baseSpeed: Float,
            outDelayCompensationMs: Double,
        ): Double =
            plan.outMediaAt(plan.inStartBeat) + outDelayCompensationMs -
                initialDelayMs * plan.outSpeed / plan.inSpeed -
                startLatencyMs * baseSpeed * plan.outSpeed

        /** Maximum time a custom transition may spend decoding missing analysis before proceeding with cache/fallback. */
        fun customAnalysisBudgetMs(
            outStartMs: Long,
            currentPositionMs: Long,
            speed: Float,
            testJump: Boolean,
        ): Long {
            if (testJump) return 60_000L
            val mediaRoom = (outStartMs - currentPositionMs).coerceAtLeast(0L)
            val wallRoom = (mediaRoom / speed.coerceAtLeast(0.25f)).toLong()
            return (wallRoom - CustomAnalysisReserveMs).coerceAtLeast(0L)
        }
    }
}
