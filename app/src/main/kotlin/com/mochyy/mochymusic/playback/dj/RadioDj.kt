package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import com.mochyy.mochymusic.constants.qoreAudioProfileOf
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.utils.OfflineMode
import com.mochyy.mochymusic.utils.PreferencesCache
import com.mochyy.mochymusic.utils.dataStore
import kotlinx.coroutines.*
import java.io.File
import java.util.Calendar

/** Exactly one speech job, whether the song, the hour, or both are due. Main thread only. */
internal class RadioDj(context: Context, database: MusicDatabase, private val outputDevice: () -> AudioDeviceInfo?, private val pauseAllowed: (ExoPlayer) -> Boolean, private val masterGain: () -> Float = { 1f }, private val transitionBoundaryMs: (ExoPlayer) -> Long? = { null }, private val historyAllowed: () -> Boolean = { true }, private val session: LyraSession = LyraSession(), private val nativeVoiceWindow: (ExoPlayer, Long, Long) -> Boolean? = { _, _, _ -> null }, private val nextQuietWindow: (androidx.media3.common.MediaItem, Long, Long) -> Boolean? = { _, _, _ -> null }, private val applyVolume: () -> Unit) {
    private val app = context.applicationContext
    private val prefs = DjVoice.prefs(app)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val gate = DjAnnouncementGate()
    private val hours = HourSchedule(240_000L)
    private var lastLyraClockStyle: String? = null
    private val facts = HourSchedule(600_000L)
    private val scheduler = FmSmartScheduler()
    private var lastDiagnosticsAt = -1000L
    private var lastDiagnostics = ""
    private val rotation = FmPhraseRotation({ prefs.getString("fmRotation_" + it, null) }, { key, value -> prefs.edit().putString("fmRotation_" + key, value).apply() })
    private val intelligence = FmIntelligence(rotation)
    private val temporalCadence = FmTemporalCadence()
    private val diversity = FmPhraseDiversity(prefs.getString("fmPhraseHistoryV3", null)) {
        prefs.edit().putString("fmPhraseHistoryV3",it).apply()
    }
    private val privateDiversity = FmPhraseDiversity()
    private val privateRotation = FmPhraseRotation()
    private fun phraseIndex(key: String, phrases: List<String>, remember: Boolean = historyAllowed()): Int {
        val memory = if (remember) diversity else privateDiversity
        val bag = if (remember) rotation else privateRotation
        return bag.peek(key, phrases.size, memory.blocked(phrases), memory.preferred(phrases))
    }
    private val delivery = FmDeliveryDirector()
    private val continuity = FmContinuity()
    private val intro = SmartIntroLoader(database, scope)
    private var activeIntroEnd: Long? = null
    private val bulletins = FmBulletinCoordinator(app, prefs, scope)
    private val contextSchedule = HourSchedule(600_000L)
    private val contextMemory = FmContextMemory(prefs.getString("fmContextFactsV2",null)) {
        prefs.edit().putString("fmContextFactsV2",it).apply()
    }
    private val contextEngine = FmContextEngine(
        alreadySpoken = { historyAllowed() && contextMemory.contains(it) },
        rememberSpoken = { if (historyAllowed()) contextMemory.consume(it) }
    )
    private val contextLoader = FmContextLoader(app, database, scope, historyAllowed)
    private var currentKey: String? = null
    private var active: Job? = null
    private var stageJob: Job? = null
    private var clockStageJob: Job? = null
    private var activeDjClock = false
    private var clockPlaybackIntent = false
    private var nextClockStageAttemptAt = 0L
    fun ownsDjClock(): Boolean = activeDjClock && voiceSession.live
    private var reservedSong: SongDraft? = null
    private var speculativeEntry: String? = null
    private var stagedHourSlot: Long = 0L
    @Volatile private var lastPreloadCause: String = "idle"
    internal fun lastPreloadDiagnostic(): String = lastPreloadCause
    private data class SongDraft(
        val fromKey: String, val mediaId: String, val title: String, val artist: String,
        val genre: String?, val hour: Int, val profile: FmPersonality, val remember: Boolean,
        val phrasesEnabled: Boolean, val phrase: String?, val contextual: String?,
        val temporal: TemporalChoice?, val use: FmPhraseUse?, val until: Long,
    ) {
        fun matches(id: String?, title: String, artist: String, now: Long) =
            mediaId == id && this.title == title && this.artist == artist && now <= until
    }

    // Set synchronously by MusicService on the main thread, including route changes.
    var liveFxBusy: () -> Boolean = { false }

    fun setDjLive(active: Boolean) {
        voiceSession.setLive(active) {
            explicitPause = null
            explicitResume = null
            if (active) LyraSpeechRequests.consume(targetMediaId)
            // Invalidate pending synthesis and release only an FM-owned pause.
            disableByUser()
            updateStatus(if (active) "DJ QORE · solo hora si está habilitada" else "Esperando siguiente evento")
        }
    }

    private fun cancelStaging(keepReservation: Boolean = false, includeClock: Boolean = false) {
        if (!keepReservation) {
            stageJob?.cancel()
            stageJob = null
            reservedSong = null
            DjVoice.clearStage()
        }
        if (includeClock) {
            clockStageJob?.cancel()
            clockStageJob = null
            stagedHourSlot = 0L
            nextClockStageAttemptAt = 0L
            DjVoice.clearClockStage()
        }
    }

    private fun songMessage(phrase: String?, title: String, artist: String): String =
        (phrase?.trimEnd(':', '.', '…')?.plus(": ") ?: "Suena ") +
            title + if (artist.isBlank()) "." else ", de $artist."
    private var target: ExoPlayer? = null
    private var targetMediaId: String? = null
    private var targetEntryKey: String? = null
    private var targetTransportEpoch = -1L
    private var speechRouteId: Int? = null
    private var generation = 0L
    private var status = ""
    @Volatile var musicMultiplier = 1f
        private set
    private val personalities = FmPersonalityEngine { path -> app.assets.open(path).bufferedReader().use { it.readText() } }
    private data class TemporalChoice(val key: String, val size: Int, val phrase: String, val band: FmTimeBand, val index: Int)

    private fun temporalPhrase(profile: FmPersonality, hour: Int, mediaId: String): TemporalChoice? {
        if (!temporalCadence.prefersTemporal(mediaId)) return null
        val band = FmTimeBand.fromHour(hour)
        val bank = personalities.temporal
        val phrases = bank.entries(band, profile)
        val key = bank.rotationKey(band, profile)
        val index = phraseIndex(key, phrases)
        return TemporalChoice(key, phrases.size, phrases[index], band, index)
    }
    private var lastBlocked: String? = null
    private val performanceHandoff = FmPerformanceHandoff()

    fun onPerformanceStart(key: String?) {
        if (openingEnabled()) performanceHandoff.begin(key, transportEpoch, SystemClock.elapsedRealtime())
    }

    fun onPerformanceHandoff(key: String?) {
        performanceHandoff.release(key, transportEpoch, SystemClock.elapsedRealtime())
    }

    private var transitionKey: String? = null
    private var preparingTransition = false
    private var pausedDeck: ExoPlayer? = null
    private val _speechState = kotlinx.coroutines.flow.MutableStateFlow(false)
    val speechState: kotlinx.coroutines.flow.StateFlow<Boolean> = _speechState
    private var speechInProgress = false
        set(value) { field = value; _speechState.value = value }
    val preparingOpening = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var openingFailed = false
    private var arrivalKey: String? = null
    private var arrivalUntil = 0L
    private var firstArrival = true
    private var openingId: Long? = null
    private var skippedKey: String? = null
    private val replies = LyraReplyQueue()
    private val voiceSession = FmVoiceSession(replies)
    private var speechOutput: ExoPlayer? = null
    private var replyActive = false
    private var activeVoiceAllowed: (() -> Boolean)? = null
    private var explicitPause: Pair<String, Long>? = null
    private var explicitPauseDay: Int = -1
    private var explicitResume: String? = null

    fun userPaused(entry: String?) {
        explicitPause = entry?.let { it to SystemClock.elapsedRealtime() }
        explicitPauseDay = if (entry != null) Calendar.getInstance().get(Calendar.DAY_OF_YEAR) else -1
        explicitResume = null
    }

    fun userResumed(entry: String?) {
        val pause = explicitPause
        val pauseDay = explicitPauseDay
        explicitPause = null
        explicitPauseDay = -1
        val nowDay = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        val crossDay = pauseDay >= 0 && pauseDay != nowDay
        // P05-A04: Restore explicit user pause resumption (>= 1.5 s) with deduplication and real day-change check.
        if (pause != null && FmClockOnlyPolicy.allowsResumeAnnouncement(voiceSession.profile) &&
            FmSessionSyncPolicy.shouldTriggerResumeReply(
                pauseDurationMs = SystemClock.elapsedRealtime() - pause.second,
                sameEntry = pause.first == entry,
                crossDay = crossDay,
                taskRemovedWhileIdle = false,
                explicitUserPause = true,
            ) && prefs.getBoolean("announceSongs", true) && currentKey == entry && gate.wasAnnounced())
            explicitResume = entry
    }

    fun queueReply(text: String): Boolean {
        if (!openingEnabled()) return false
        // A direct Lyra command confirmation takes precedence over generic resume.
        explicitResume = null
        return voiceSession.offer(text, SystemClock.elapsedRealtime())
    }

    /** Explicit replies use the same active-job ownership and speech deck as FM.
     * They may play over a paused song without altering the user's transport intent. */
    private fun startReply(reply: LyraReplyQueue.Reply, deck: ExoPlayer) {
        if (!openingEnabled()) return
        cancelStaging(keepReservation = reservedSong != null)
        val epoch = ++generation
        val intent = transportEpoch
        val device = outputDevice()
        val provider = DjVoice.provider(app)
        val clips = mutableListOf<File>()
        var activeProgressive: ProgressiveFishStream? = null
        var started = false
        replyActive = true
        target = deck
        speechRouteId = device?.id
        fun valid() = generation == epoch && transportEpoch == intent && openingEnabled() &&
            lastBlocked == null && pauseAllowed(deck) && DjVoice.provider(app) == provider && activeVoiceAllowed?.invoke() != false &&
            SpeechRouteGuard.matches(device?.id, outputDevice()?.id)
        active = scope.launch {
            try {
                updateStatus("Generando respuesta de Lyra…")
                if (!valid()) throw CancellationException("Respuesta obsoleta")
                val prepared = DjVoice.prepare(app, provider, reply.text)
                activeProgressive = prepared.progressiveStream
                clips += prepared.files
                ensureActive()
                if (generation != epoch) throw CancellationException("Respuesta obsoleta")
                activeVoiceAllowed = { openingEnabled() && DjVoice.preparedAllowed(app, prepared.source, provider) }
                if (!valid()) throw CancellationException("Respuesta obsoleta")
                DjVoice.playAll(app, prepared.files, preferredDevice = device, masterGain = masterGain,
                    bindOutput = { speechOutput = it },
                    confirmSignalPosition = true, progressiveStream = prepared.progressiveStream,
                    beforeStart = {
                        if (!valid()) throw CancellationException("Salida de voz no disponible")
                    }, onStart = {
                        if (!valid()) throw CancellationException("Respuesta obsoleta")
                        started = true
                        speechInProgress = true
                        replies.complete(reply, SystemClock.elapsedRealtime())
                        DjVoice.recordAudibleProvider(app, prepared.source)
                        updateStatus("Reproduciendo respuesta de Lyra")
                        if (deck.isPlaying) ramp(DjVoice.musicGain(DjVoice.musicPercent(app)), FmLyraReliability.clockAttackMs(DjVoice.attack(app))) { valid() }
                    })
                if (valid()) ramp(1f, DjVoice.release(app)) { valid() }
                updateStatus("Respuesta de Lyra reproducida")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation == epoch && !started) {
                    val failure = error as? DjVoice.SpeechOutputFailure
                    replies.fail(reply, SystemClock.elapsedRealtime(), failure?.retryAtElapsed, failure?.attempted != false)
                    updateStatus("Error de respuesta: " + (failure?.diagnostic ?: error.javaClass.simpleName))
                }
            } finally {
                runCatching { activeProgressive?.close() }
                clips.forEach { runCatching { DjVoice.removeTemporary(app,it) } }
                if (generation == epoch) {
                    replyActive = false
                    activeVoiceAllowed = null
                    target = null
                    speechRouteId = null
                    speechInProgress = false
                    volume(1f)
                }
            }
        }
    }

    fun skipOpening(id: Long) {
        if (openingId != id || pausedDeck == null) return
        val deck = pausedDeck ?: return
        val mediaId = deck.currentMediaItem?.mediaId ?: return
        if (deck !== target || targetEntryKey != currentKey || targetMediaId != mediaId ||
            transportEpoch != targetTransportEpoch || !pauseAllowed(deck) ||
            !resumable(deck, true)) return
        skippedKey = currentKey
        LyraSpeechRequests.consume(mediaId)
        generation++
        pausedDeck = null
        cancelStaging()
        deck.play()
        session.continueWithoutVoice(id, mediaId)
        cancel()
        updateStatus("Introducción omitida por el usuario")
    }

    fun retryOpening(id: Long) {
        val deck = pausedDeck ?: return
        if (openingId != id || !openingFailed || deck !== target || deck.playWhenReady ||
            currentKey != targetEntryKey || deck.currentMediaItem?.mediaId != targetMediaId ||
            transportEpoch != targetTransportEpoch || !pauseAllowed(deck) || lastBlocked != null) return
        val previous = active
        scope.launch {
            previous?.join()
            if (openingId != id || !openingFailed || pausedDeck !== deck || deck.playWhenReady ||
                currentKey != targetEntryKey || deck.currentMediaItem?.mediaId != targetMediaId ||
                !pauseAllowed(deck) || lastBlocked != null || !session.retry(id)) return@launch
            openingFailed = false
            gate.reset()
            gate.observe(currentKey)
            scheduler.trackChanged()
            tick(deck, currentKey, null, opening = true)
            if (active?.isCompleted != false && openingId == id && !speechInProgress)
                holdOpeningFailure(id, "No se pudo preparar la introducción")
        }
    }

    fun cancelOpening(id: Long) {
        if (openingId != id) return
        skippedKey = currentKey
        LyraSpeechRequests.consume(pausedDeck?.currentMediaItem?.mediaId)
        generation++
        cancelStaging()
        cancel()
        updateStatus("Sesión de Lyra cancelada")
    }

    private fun holdOpeningFailure(id: Long, reason: String) {
        if (openingId != id || pausedDeck == null) return
        openingFailed = true
        preparingOpening.value = false
        speechInProgress = false
        activeVoiceAllowed = null
        volume(1f)
        session.fail(id, reason.take(160))
        prefs.edit().putString("fmVoiceDiagnostic", reason.take(160)).apply()
        updateStatus("Error de apertura · espera decisión del usuario")
    }

    private fun closeOpening() {
        openingId?.let { session.close(it) }
        openingId = null
        preparingOpening.value = false
        openingFailed = false
    }
    fun ownsPause(deck: ExoPlayer) = pausedDeck === deck

    private fun profileAllowsLyra() = qoreAudioProfileOf(PreferencesCache.current(app.dataStore)).allowLyra

    private fun voiceEnabled() = prefs.getBoolean("enabled", false) && profileAllowsLyra()
    fun openingEnabled() = !voiceSession.live && voiceEnabled()

    fun openingAllowed(deck: ExoPlayer, positionMs: Long, registered: Boolean = true, play: Boolean = true): Boolean {
        if (!registered || !play || !openingEnabled()) return false
        return LyraPreRoll.allowed(registered, play, positionMs,
            FmAdaptivePolicy.mode(prefs.getString("fmIntroMode", "adaptive")), pauseAllowed(deck))
    }

    /** The queue is installed and buffering with playWhenReady=false. Only the
     * existing FM job owns this pause; provider failure waits for user action. */
    fun startOpening(deck: ExoPlayer, entry: String?): Boolean {
        if (deck.playWhenReady || !openingAllowed(deck, deck.currentPosition)) return false
        val id = deck.currentMediaItem?.mediaId
        if (LyraSpeechRequests.peek(id) == null) return false
        // Replacing a queue with the same recording can retain its Media3 entry key.
        cancelForTransport()
        skippedKey = null
        gate.reset()
        gate.observe(entry ?: id)
        try {
            tick(deck, entry, null, opening = true)
        } catch (e: Exception) {
            cancelForTransport()
            reportFailure(e.javaClass.simpleName)
            return false
        }
        return pausedDeck === deck
    }

    private fun listeningSession(player: ExoPlayer?, key: String?, opening: Boolean = false): Boolean =
        FmSmartScheduler.listening(
            hasEntry = !key.isNullOrBlank(),
            playIntent = player?.playWhenReady == true,
            playableState = player?.playbackState == androidx.media3.common.Player.STATE_READY ||
                player?.playbackState == androidx.media3.common.Player.STATE_BUFFERING,
            audible = player?.isPlaying == true,
            ownedPause = player != null && ownsPause(player),
            opening = opening,
        )

    /**
     * Task dismissal with background playback enabled is not a transport
     * action. If an introduction owns the pause, release it using the same
     * entry/route/focus guards as normal FM cancellation: MediaSessionService
     * can stop itself when playback is no longer ongoing. Never resume a
     * user-owned pause, or clear the current announcement just because the
     * UI disappeared while music and speech continue.
     */
    fun onTaskRemoved(player: ExoPlayer) {
        if (ownsPause(player)) {
            openingId?.let { cancelOpening(it) } ?: disableByUser()
        }
        if (!listeningSession(player, player.currentMediaItem?.mediaId)) {
            scheduler.taskRemovedWhileIdle(SystemClock.elapsedRealtime())
            cancelForTransport()
        }
    }

    private fun resumable(deck: ExoPlayer, opening: Boolean) = !deck.playWhenReady &&
        (deck.playbackState == androidx.media3.common.Player.STATE_READY ||
            (opening && deck.playbackState == androidx.media3.common.Player.STATE_BUFFERING))

    /** Called on the service main thread. Release only the pause owned by FM. */
    fun disableByUser() {
        performanceHandoff.clear()
        replies.clear()
        val deck = pausedDeck
        val resume = deck != null && deck === target &&
            FmAdaptivePolicy.canResume(true,
                targetEntryKey != null && currentKey == targetEntryKey &&
                    targetMediaId != null && deck.currentMediaItem?.mediaId == targetMediaId,
                transportEpoch == targetTransportEpoch,
                SpeechRouteGuard.matches(speechRouteId, outputDevice()?.id),
                resumable(deck, openingId != null),
                lastBlocked != null || !pauseAllowed(deck))
        if (active?.isActive == true && !speechInProgress) interruptUnheard(SystemClock.elapsedRealtime())
        generation++
        cancelStaging(includeClock = true)
        cancel()
        if (resume) runCatching { deck?.play() }
    }
    private var transportEpoch = 0L
    fun cancelForTransport(discardReplies: Boolean = false, incomingMediaId: String? = null) {
        if (discardReplies) { replies.clear(); explicitPause = null; explicitResume = null }
        performanceHandoff.clear()
        // The hour is tied to a live DJ session, not a particular natural song handoff.
        if (FmClockOnlyPolicy.preservesNaturalHandoff(activeDjClock, voiceSession.live, incomingMediaId, discardReplies)) return
        transportEpoch++
        cancelStaging(
            keepReservation = FmSessionSyncPolicy.shouldPreserveStagedSynthesis(
                discardReplies = discardReplies,
                incomingMediaId = incomingMediaId,
                reservedMediaId = reservedSong?.mediaId,
            ),
        )
        if (pausedDeck != null || preparingTransition || active?.isActive == true) {
            if (active?.isActive == true && !speechInProgress) interruptUnheard(SystemClock.elapsedRealtime())
            pausedDeck = null
            generation++
            cancel()
        }
    }

    private fun interruptUnheard(now: Long) {
        gate.interrupted(now)
        intelligence.interruptGreeting(now)
    }

    private fun updateStatus(value: String) {
        if (status == value) return
        status = value
        prefs.edit().putString("automaticStatus", value).apply()
    }
    fun isSpeechAudible(): Boolean = speechInProgress

    fun isBusyForNativeAnalysis(): Boolean = active?.isActive == true || pausedDeck != null || speechInProgress ||
        preparingOpening.value || preparingTransition || musicMultiplier != 1f

    fun reportFailure(reason: String) { updateStatus("Error del disparador: " + reason.take(80)) }
    private fun volume(value: Float) { musicMultiplier = value.coerceIn(0f,1f); runCatching { applyVolume() } }
    private suspend fun ramp(to: Float, duration: Int, stillCurrent: () -> Boolean = { true }) {
        val from = musicMultiplier
        val start = SystemClock.elapsedRealtime()
        while (stillCurrent()) {
            val progress = (SystemClock.elapsedRealtime() - start).toFloat() / duration.coerceAtLeast(1)
            volume(SpeechLimiter.ramp(from, to, progress))
            if (progress >= 1f) break
            delay(16)
        }
    }

    fun tickIntervalMs(playIntent: Boolean, volumePending: Boolean): Long =
        FmEfficiencyPolicy.tickIntervalMs(
            enabled = voiceEnabled(),
            playIntent = playIntent,
            speechActive = active?.isCompleted == false || pausedDeck != null || preparingTransition || musicMultiplier != 1f || replies.hasPending(SystemClock.elapsedRealtime()),
            volumePending = volumePending
        )

    fun tick(player: ExoPlayer?, entryId: String?, transportBlock: String?, opening: Boolean = false) {
        if (opening && !openingEnabled()) return
        val item = player?.currentMediaItem
        val id = item?.mediaId
        val key = id?.takeIf { it.isNotBlank() }?.let { entryId?.takeIf(String::isNotBlank) ?: it }
        val now = SystemClock.elapsedRealtime()
        val enabled = voiceEnabled()
        val normal = enabled && !voiceSession.live
        val isTransition = transportBlock == "Esperando transición"
        val djClockMode = enabled && voiceSession.live && prefs.getBoolean("time", false)
        val blocked = FmClockOnlyPolicy.effectiveBlock(djClockMode, transportBlock)
        lastBlocked = blocked
        clockPlaybackIntent = djClockMode && player != null && player.playWhenReady && blocked == null &&
            (player.isPlaying || isTransition || player.playbackState == androidx.media3.common.Player.STATE_BUFFERING)
        // Replies don't require a playing song. Keep the exact same focus/route
        // guards and never let the scheduler start a second speech job.
        if (replyActive) {
            if (!normal || player == null || blocked != null || !pauseAllowed(player) ||
                target !== player || activeVoiceAllowed?.invoke() == false || !SpeechRouteGuard.matches(speechRouteId, outputDevice()?.id)) {
                generation++
                cancel()
                return
            } else if (!speechInProgress && currentKey != key) {
                // Unheard secondary replies may be retried later, not block a
                // fresh song while still waiting on the remote synthesizer.
                generation++
                cancel()
            } else return
        }
        val ownedPause = pausedDeck != null && pausedDeck === player
        // Voice is already on disk; a brief network stall in the music is not a reason to cut it.
        val continuingSpeech = speechInProgress && target === player && player?.playWhenReady == true &&
            player.playbackState == androidx.media3.common.Player.STATE_BUFFERING
        val playing = enabled && (player?.isPlaying == true || ownedPause || continuingSpeech || opening || clockPlaybackIntent) && key != null
        // Buffering and an FM-owned pause remain one listening session even
        // when the locutor has been switched off; ENDED/IDLE with a stale play
        // intent does not. A new true session gets its contextual greeting.
        val playbackSession = listeningSession(player, key, opening)
        val sessionPlaying = playing || (enabled && isTransition && playbackSession)
        val day = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        if (playbackSession && firstArrival && (player?.isPlaying == true || opening)) {
            firstArrival = false
            arrivalKey = key
            arrivalUntil = now + FmLyraReliability.ArrivalWindowMs
        }
        when (scheduler.observePlayback(now, playbackSession, day)) {
            FmSmartScheduler.PlaybackChange.NEW_SESSION -> {
                intelligence.resetGreeting()
                arrivalKey = key
                arrivalUntil = if (player?.isPlaying == true || opening) now + FmLyraReliability.ArrivalWindowMs else 0L
                cancelStaging()
                continuity.reset()
                gate.reset()
                gate.observe(key)
                skippedKey = null
            }
            FmSmartScheduler.PlaybackChange.RESUMED -> {
                if (enabled) {
                    // Only unheard, exhausted interventions recover one extra
                    // attempt. A short resume does not repeat an audible song
                    // announcement or a greeting already played this session.
                    if (currentKey == key) gate.rearmUnheardOnResume()
                    intelligence.rearmUnheardOnResume()
                }
            }
            FmSmartScheduler.PlaybackChange.NONE -> Unit
        }
        val hourPending = hours.tick(now, System.currentTimeMillis(), enabled && player?.isPlaying == true,
            enabled && prefs.getBoolean("time", false), DjVoice.hourInterval(app),
            prefs.getBoolean("clockAligned", true), keepPending = enabled && playbackSession)
        val factPending = facts.tick(now, System.currentTimeMillis(), sessionPlaying,
            normal && prefs.getBoolean("fmFacts", false), prefs.getInt("fmFactsInterval", 30), false)
        val contextEnabled = normal && prefs.getBoolean("fmContext", false)
        val contextPending = contextSchedule.tick(now, System.currentTimeMillis(), sessionPlaying,
            contextEnabled, prefs.getInt("fmContextInterval", 15), false)
        val sessionContext = opening && LyraSpeechRequests.peek(id) == LyraSpeechKind.SURPRISE
        if (!contextEnabled && !sessionContext && openingId == null) contextLoader.clear()
        if (!contextEnabled) contextEngine.reset()
        bulletins.tick(now, System.currentTimeMillis(), sessionPlaying, normal)
        if (now - lastDiagnosticsAt >= 1000L) {
            lastDiagnosticsAt = now
            val diag = "Hora: " + (if (!prefs.getBoolean("time", false)) "desactivada" else if (hourPending) "pendiente" else "esperando intervalo") +
                " · Curiosidades: " + (if (!prefs.getBoolean("fmFacts", false)) "desactivadas" else if (factPending) "pendientes" else "esperando intervalo") +
                " · Contexto musical: " + (if (!contextEnabled) "desactivado" else if (contextPending) "pendiente de datos o ventana" else "esperando intervalo") +
                " · " + bulletins.diagnostic(now,System.currentTimeMillis())
            if (diag != lastDiagnostics) { lastDiagnostics = diag; prefs.edit().putString("fmSchedulerStatus",diag).apply() }
        }
        if (!enabled) {
            replies.clear()
            if (active?.isActive == true || pausedDeck != null || stageJob?.isActive == true || clockStageJob?.isActive == true || reservedSong != null) disableByUser()
            intro.clear()
            scheduler.reset(preserveIdle = true)
            if (currentKey != null) { generation++; currentKey = null; gate.reset(); continuity.reset() }
            cancel()
            updateStatus(if (profileAllowsLyra()) "Locutor desactivado" else "Locutor suspendido por el perfil de audio")
            return
        }
        if (currentKey != key || (target != null && target !== player)) {
            val incoming = reservedSong?.let { draft ->
                draft.fromKey == currentKey && draft.matches(id,
                    item?.mediaMetadata?.title?.toString()?.trim().orEmpty(),
                    item?.mediaMetadata?.artist?.toString().orEmpty(), now)
            } == true
            cancelStaging(keepReservation = incoming)
            if (currentKey != key) scheduler.trackChanged()
            val keepClock = ownsDjClock() && clockPlaybackIntent
            if (!keepClock) generation++
            currentKey = key
            skippedKey = null
            transitionKey = key.takeIf { isTransition && player?.playWhenReady == true }
            intro.clear()
            gate.observe(key)
            if (keepClock) {
                target = player
                targetMediaId = id
                targetEntryKey = key
            } else cancel()
        }
        if (!isTransition) transitionKey = null
        if (arrivalKey != key) { arrivalKey = null; arrivalUntil = 0L }
        else if (arrivalKey != null && arrivalUntil == 0L && player?.isPlaying == true)
            arrivalUntil = now + FmLyraReliability.ArrivalWindowMs
        // An explicit pre-roll failure owns the paused deck until user chooses.
        // A lost focus or temporary route change cannot silently start the music.
        if (!opening && openingId != null && ownedPause) {
            if (player?.playWhenReady == true) { cancelForTransport(); return }
            if (openingFailed) return
            if (blocked != null || player == null || !pauseAllowed(player) ||
                !SpeechRouteGuard.matches(speechRouteId, outputDevice()?.id)) {
                openingId?.let { holdOpeningFailure(it, "Salida de audio no disponible") }
                active?.cancel()
                return
            }
        }
        if (explicitResume != null) {
            if (explicitResume != key || !normal) explicitResume = null
            else if (playing && blocked == null) {
                if (!replies.hasPending(now)) voiceSession.offer("Reanudamos la música.", now)
                explicitResume = null
            }
        }
        // A paused user's requested reply is still supported. During playback,
        // decide song/greeting priority before a secondary reply can own voice.
        if (!playing && !opening && normal && blocked == null && player != null && pauseAllowed(player) &&
            active?.isCompleted != false) {
            replies.next(now)?.let { startReply(it, player); return }
        }
        val allowTransitionPreparation = !djClockMode && FmTransitionPolicy.canPrepare(isTransition, transitionKey, key)
        if ((blocked != null && !allowTransitionPreparation) || (!playing && !(allowTransitionPreparation && sessionPlaying)) || player == null || item == null || key == null) {
            // A natural transition may keep a completed exact clip. Manual/focus
            // interruptions must clear any speculative work and its bytes.
            if (reservedSong != null) cancelStaging(keepReservation = isTransition)
            contextLoader.stop()
            if (active?.isActive == true) {
                if (!speechInProgress) interruptUnheard(now)
                generation++; pausedDeck = null; cancel()
            }
            updateStatus(blocked ?: "Esperando reproducción")
            return
        }
        val introEnabled = opening || prefs.getBoolean("fmSmartIntro", true)
        val mode = if (opening) "pause" else if (introEnabled) FmAdaptivePolicy.mode(prefs.getString("fmIntroMode", "adaptive")) else "overlay"
        if (introEnabled && !opening && id != null) intro.load(key, id) else if (!opening) intro.clear()
        val metadata = item.metadata?.takeIf { it.id == id }
        if ((contextEnabled || sessionContext) && metadata != null && (opening || openingId == null)) {
            val nextIndex = player.nextMediaItemIndex
            val nextMetadata = if (nextIndex in 0 until player.mediaItemCount && nextIndex != player.currentMediaItemIndex)
                player.getMediaItemAt(nextIndex).metadata else null
            contextLoader.refresh(metadata, if (opening) null else nextMetadata, prefs.getBoolean("fmContextArtist",true), opening)
        }
        if (active?.isCompleted == false) {
            if (activeVoiceAllowed?.invoke() == false) { disableByUser(); return }
            if (blocked != null && !preparingTransition) { generation++; pausedDeck = null; cancel(); return }
            if (ownedPause && (player.playWhenReady || !pauseAllowed(player))) { cancelForTransport(); return }
            val end = activeIntroEnd
            if (active?.isActive == true && end != null && SmartIntroWindow.stop(end, player.currentPosition)) {
                if (FmTransitionPolicy.stopsAtIntroEnd(mode)) {
                    generation++; gate.interrupted(now); cancel()
                    updateStatus("Ventana instrumental terminada")
                    return
                }
                // Adaptive mode finishes the spoken sentence over the ducked music.
                activeIntroEnd = null
            }
            if (active?.isActive == true && !SpeechRouteGuard.matches(speechRouteId, outputDevice()?.id)) {
                generation++; gate.interrupted(now); cancel()
                updateStatus("Salida de audio cambiada · locución cancelada")
            }
            return
        }
        val title = item.mediaMetadata.title?.toString()?.trim().orEmpty()
        val lyraKind = if (normal) LyraSpeechRequests.peek(id) else null
        val announceSongs = normal && prefs.getBoolean("announceSongs", true)
        val announceGreeting = normal && prefs.getBoolean("fmGreeting", false)
        fun inAnnouncementWindow() = FmLyraReliability.songWindow(player.currentPosition, opening, allowTransitionPreparation) ||
            FmLyraReliability.arrivalWindow(arrivalKey == key, SystemClock.elapsedRealtime(), arrivalUntil) ||
            performanceHandoff.inWindow(key, transportEpoch, SystemClock.elapsedRealtime(),
                allowTransitionPreparation && lastBlocked == "Esperando transición")
        val inSongWindow = inAnnouncementWindow()
        if (!inSongWindow && reservedSong?.mediaId == id && reservedSong?.fromKey != key) cancelStaging()
        val songPending = inSongWindow && FmLyraReliability.songEligible(lyraKind != null, announceSongs,
            key == skippedKey, title.isNotBlank(), gate.canStart(now, if (lyraKind != null) 0L else prefs.getInt("interval", 0).coerceIn(0,60) * 60_000L))
        // Greeting is once per listening session rather than once per calendar day.
        val greetingPending = key != skippedKey && intelligence.greetingDue(announceGreeting, now)
        val crossmixProfile = voiceSession.profile
        if (!opening && !songPending && !(greetingPending && inSongWindow) &&
            !(hourPending && hours.pendingAge(now) >= 20_000L) && blocked == null && pauseAllowed(player) &&
            FmClockOnlyPolicy.allowsAutomaticReply(crossmixProfile)) {
            replies.next(now)?.let { startReply(it, player); return }
        }
        // Detect edited/reordered upcoming entries before any speculative work can
        // be reused. One cloud attempt per outgoing entry, even after queue edits.
        reservedSong?.takeIf { it.fromKey == key }?.let { draft ->
            val nextIndex = player.nextMediaItemIndex
            val upcoming = if (nextIndex in 0 until player.mediaItemCount && nextIndex != player.currentMediaItemIndex)
                player.getMediaItemAt(nextIndex) else null
            if (!announceSongs || DjVoice.provider(app) != "fish" || draft.remember != historyAllowed() ||
                !draft.matches(upcoming?.mediaId, upcoming?.mediaMetadata?.title?.toString()?.trim().orEmpty(),
                    upcoming?.mediaMetadata?.artist?.toString().orEmpty(), now)) cancelStaging()
        }
        val contextCandidate = if (contextPending && metadata != null) {
            val enabledKinds = FmContextKind.values().filter { prefs.getBoolean(it.prefKey, true) }.toSet()
            contextLoader.artistFact(metadata)?.takeIf { FmContextKind.ARTIST in enabledKinds } ?:
                contextEngine.select(contextLoader.snapshot(metadata), enabledKinds)
        } else null
        // Disabling Fish for bulletins is a privacy choice, not permission to use Android.
        val provider = DjVoice.provider(app)
        val externalCandidates = bulletins.candidates(now, System.currentTimeMillis())
            .takeIf { provider == "android" || prefs.getBoolean("fishBulletins", true) }.orEmpty()
        val readyKinds = mutableSetOf<FmIntervention>()
        if (songPending) readyKinds += FmIntervention.SONG
        if (greetingPending) readyKinds += FmIntervention.GREETING
        if (hourPending) readyKinds += FmIntervention.HOUR
        if (factPending) readyKinds += FmIntervention.FACT
        if (contextCandidate != null) readyKinds += FmIntervention.CONTEXT
        externalCandidates.forEach { readyKinds += if (it.kind == BulletinKind.WEATHER) FmIntervention.WEATHER else FmIntervention.NEWS }
        // Objective B1: In Qore Live DJ (Performance), enforce temporary Clock Only without altering saved prefs.
        if (FmClockOnlyPolicy.isClockOnlyActive(crossmixProfile, enabled)) {
            readyKinds.retainAll { FmClockOnlyPolicy.allowsIntervention(it, crossmixProfile, enabled) }
        }
        val introEnd = if (introEnabled) intro.end else null
        // Strict intro remains an explicit user choice. Adaptive mode never requires timed lyrics for periodic services.
        if (!djClockMode && introEnabled && mode == "intro" && (introEnd == null ||
                !SmartIntroWindow.fits(introEnd, player.currentPosition, 1500L, player.playbackParameters.speed, DjVoice.attack(app).toLong()))) {
            updateStatus("Solo introducciones · esperando ventana instrumental")
            return
        }
        fun speechFitsWindow(durationMs: Long, attackMs: Long): Boolean {
            val position = player.currentPosition
            val speed = player.playbackParameters.speed
            val releaseMs = DjVoice.release(app).toLong()
            return FmSpeechWindow.fits(position, player.duration, transitionBoundaryMs(player),
                    speed, durationMs, attackMs, releaseMs)
        }
        fun acousticWindow(durationMs: Long): Boolean? {
            val position = player.currentPosition
            val buffer = DjVoice.attack(app).toLong() + DjVoice.release(app).toLong()
            val end = position + kotlin.math.ceil((durationMs + buffer) * player.playbackParameters.speed.toDouble()).toLong()
            return runCatching { nativeVoiceWindow(player, position, end) }.getOrNull()
        }
        val mayPauseForPending = introEnabled && mode in setOf("adaptive", "pause") && pauseAllowed(player) &&
            readyKinds.any { it == FmIntervention.SONG || it == FmIntervention.GREETING }
        val djClockUrgent = voiceSession.live && hourPending
        if (readyKinds.isNotEmpty() && !allowTransitionPreparation && !mayPauseForPending && !djClockUrgent &&
            !speechFitsWindow(FmLyraReliability.estimatedSpeechMs(songPending,greetingPending,hourPending), DjVoice.attack(app).toLong())) {
            updateStatus("FM · esperando ventana antes de la transición")
            return
        }
        if (!songPending && !greetingPending && !allowTransitionPreparation && !djClockUrgent && readyKinds.isNotEmpty()) {
            val quietForHour = if (hourPending) acousticWindow(2200L) else null
            val quietForPeriodic = if (readyKinds.any { it != FmIntervention.HOUR }) acousticWindow(4000L) else null
            if (hourPending && LyraSmartSpeech.shouldDeferForVocals(FmIntervention.HOUR, mode, quietForHour, hours.pendingAge(now))) {
                readyKinds.remove(FmIntervention.HOUR)
            }
            if (FmIntervention.CONTEXT in readyKinds && LyraSmartSpeech.shouldDeferForVocals(FmIntervention.CONTEXT, mode, quietForPeriodic, contextSchedule.pendingAge(now))) {
                readyKinds.remove(FmIntervention.CONTEXT)
            }
            if (FmIntervention.FACT in readyKinds && LyraSmartSpeech.shouldDeferForVocals(FmIntervention.FACT, mode, quietForPeriodic, facts.pendingAge(now))) {
                readyKinds.remove(FmIntervention.FACT)
            }
            if (FmIntervention.WEATHER in readyKinds && LyraSmartSpeech.shouldDeferForVocals(FmIntervention.WEATHER, mode, quietForPeriodic, 0L)) {
                readyKinds.remove(FmIntervention.WEATHER)
            }
            if (FmIntervention.NEWS in readyKinds && LyraSmartSpeech.shouldDeferForVocals(FmIntervention.NEWS, mode, quietForPeriodic, 0L)) {
                readyKinds.remove(FmIntervention.NEWS)
            }
            if (readyKinds.isEmpty()) {
                updateStatus(if (hourPending) "Hora pendiente · buscando espacio vocal" else "Lyra · buscando pausa instrumental")
                return
            }
        }
        if (opening && (!normal || !songPending || lyraKind == null)) return
        val plan = if (opening) listOf(FmIntervention.SONG)
            else if (djClockUrgent) listOf(FmIntervention.HOUR)
            else scheduler.select(now, readyKinds, allowTransitionPreparation, preferOpening = songPending || greetingPending && inSongWindow,
                urgentClock = hourPending && hours.pendingAge(now) >= 20_000L && lyraKind == null)
        if (plan.isEmpty()) {
            val priorityStageAllowed = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.priorityVoiceStageAllowed(app)
            val clockPrestageWindow = prefs.getBoolean("time", false) && prefs.getBoolean("clockAligned", true) &&
                (voiceSession.live || prefs.getString("lyraClockStyle", "adaptive") in setOf("adaptive", "minimal")) &&
                LyraTimeSync.upcomingHourWallMs(System.currentTimeMillis(), DjVoice.hourInterval(app), true,
                    LyraTimeSync.adaptiveClockPrestageLeadMs(DjVoice.recentFishLatencies(), voiceSession.live)) != null
            if (!clockPrestageWindow && readyKinds.isEmpty() && !voiceSession.live && !allowTransitionPreparation && reservedSong == null &&
                stageJob?.isActive != true && DjVoice.provider(app) == "fish" && announceSongs) {
                val budget = com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(app)
                val position = player.currentPosition
                val boundary = transitionBoundaryMs(player)?.takeIf { it > position }
                val end = player.duration.takeIf { it > 0L }?.let { duration -> minOf(duration, boundary ?: duration) }
                val speed = player.playbackParameters.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
                val remaining = end?.let { ((it - position) / speed).toLong() } ?: -1L
                if (FmCachedStage.mayStage(gate.wasAnnounced() || !inSongWindow, prefs.getInt("interval",0) == 0, remaining, budget.metadataReserve)) {
                    val nextIndex = player.nextMediaItemIndex
                    if (nextIndex in 0 until player.mediaItemCount && nextIndex != player.currentMediaItemIndex) {
                        val next = player.getMediaItemAt(nextIndex)
                        val nextTitle = next.mediaMetadata.title?.toString()?.trim().orEmpty()
                        if (nextTitle.isNotBlank() && next.mediaId.isNotBlank() && LyraSpeechRequests.peek(next.mediaId) == null) {
                            val nextMeta = next.metadata
                            val nextGenre = nextMeta?.let { contextLoader.snapshot(it).genre?.value }
                            val localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                            val style = delivery.select(listOf(FmIntervention.SONG), nextGenre, localHour)
                            val remember = historyAllowed()
                            val phrasesEnabled = prefs.getBoolean("phrasesEnabled",true)
                            val temporal = if (phrasesEnabled) temporalPhrase(style, localHour, next.mediaId) else null
                            val contextual = if (phrasesEnabled && remember) continuity.prefix(next.mediaId,
                                nextMeta?.artists?.singleOrNull()?.id, nextGenre) else null
                            val use = if (phrasesEnabled && temporal == null && contextual == null) {
                                val phrases = personalities.bank(style).entries(FmIntervention.SONG)
                                val rotationKey = personalities.rotationKey(style,FmIntervention.SONG)
                                val index = phraseIndex(rotationKey, phrases, remember)
                                FmPhraseUse(phrases[index], rotationKey, index, phrases.size)
                            } else null
                            val phrase = temporal?.phrase ?: contextual ?: use?.template?.replace("Mochy DJ","Mochi DJ")
                            val nextArtist = next.mediaMetadata.artist?.toString().orEmpty()
                            reservedSong = SongDraft(key, next.mediaId, nextTitle, nextArtist, nextGenre, localHour,
                                style, remember, phrasesEnabled, phrase, contextual, temporal, use, now + FmCachedStage.LifetimeMs)
                            // P05-A02/A03: Priority LIGHT-thermal allowance + 12s normal-mode runway aligned with DjVoice.stageUpcoming.
                            val minCloudWindowMs = FmSessionSyncPolicy.FishServiceMarginMs
                            val allowCloud = remember && speculativeEntry != key && remaining >= minCloudWindowMs && priorityStageAllowed
                            val nextIntroQuiet = nextQuietWindow(next, 0L, 6_000L)
                            lastPreloadCause = when {
                                !allowCloud && !priorityStageAllowed -> "deferred_budget"
                                !allowCloud -> "cache_only_window"
                                nextIntroQuiet == true -> "staged_intro_instrumental"
                                nextIntroQuiet == false -> "staged_intro_vocal_aware"
                                else -> "staged_upcoming_fish"
                            }
                            if (allowCloud) speculativeEntry = key
                            stageJob = scope.launch {
                                try {
                                    if (!openingEnabled()) return@launch
                                    DjVoice.stageUpcoming(app, songMessage(phrase, nextTitle, nextArtist), style, allowCloud, remaining, isClock = false)
                                } catch(e: CancellationException) { throw e }
                                catch(_: Exception) { }
                            }
                        }
                    }
                }
            }
            // P06-A01: Independent adaptive clock pre-stage (30-45s lead) decoupled from song stageJob/reservedSong.
            if (clockStageJob?.isActive != true && now >= nextClockStageAttemptAt && DjVoice.provider(app) == "fish" &&
                prefs.getBoolean("time", false) && prefs.getBoolean("clockAligned", true) &&
                (voiceSession.live || prefs.getString("lyraClockStyle", "adaptive") in setOf("adaptive", "minimal"))) {
                val nowWall = System.currentTimeMillis()
                val clockLeadMs = LyraTimeSync.adaptiveClockPrestageLeadMs(DjVoice.recentFishLatencies(), voiceSession.live)
                val upcomingSlot = LyraTimeSync.upcomingHourWallMs(nowWall, DjVoice.hourInterval(app), clockMode = true, leadMs = clockLeadMs)
                if (upcomingSlot != null && upcomingSlot != stagedHourSlot && upcomingSlot - nowWall >= 10_000L) {
                    nextClockStageAttemptAt = now + 2_000L
                    val upcomingText = LyraTimeSync.shortClockFor(upcomingSlot)
                    val localHour = Calendar.getInstance().apply { timeInMillis = upcomingSlot }.get(Calendar.HOUR_OF_DAY)
                    val style = delivery.select(listOf(FmIntervention.HOUR), metadata?.let { contextLoader.snapshot(it).genre?.value }, localHour)
                    val allowCloud = historyAllowed() && priorityStageAllowed
                    clockStageJob = scope.launch {
                        try {
                            val evaluated = DjVoice.stageUpcoming(app, upcomingText, style, allowCloud, upcomingSlot - System.currentTimeMillis(), isClock = true)
                            if (evaluated) stagedHourSlot = upcomingSlot
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { }
                    }
                }
            }
            val waitingSong = key != skippedKey && title.isNotBlank() &&
                (lyraKind != null || announceSongs) && !gate.wasAnnounced()
            val waitingGreeting = key != skippedKey && announceGreeting && !intelligence.wasGreeted()
            val exhaustedSong = waitingSong && gate.exhausted()
            val exhaustedGreeting = waitingGreeting && intelligence.greetingExhausted()
            // Fixed, metadata-free status values for the UI and Bug Reporter.
            // Do not conceal an exhausted intervention behind "next event".
            updateStatus(when {
                voiceSession.live -> "DJ QORE · solo hora si está habilitada"
                readyKinds.isNotEmpty() -> "FM · intervención pendiente"
                exhaustedSong && exhaustedGreeting -> "Error de locución: reintentos agotados (canción y saludo)"
                exhaustedSong -> "Error de locución: reintentos agotados (canción)"
                exhaustedGreeting -> "Error de locución: reintentos agotados (saludo)"
                waitingSong || waitingGreeting -> "FM · esperando intervalo o reintento"
                else -> "Esperando siguiente evento"
            })
            return
        }
        fun permitted() = voiceSession.permits(plan, voiceEnabled(), prefs.getBoolean("time", false),
            voiceSession.live && liveFxBusy())
        if (!permitted()) {
            updateStatus("DJ QORE · hora aplazada hasta terminar la mezcla")
            return
        }
        val songDue = FmIntervention.SONG in plan
        val greetingDue = FmIntervention.GREETING in plan
        val hourDue = FmIntervention.HOUR in plan
        val factDue = FmIntervention.FACT in plan
        val contextFact = contextCandidate.takeIf { FmIntervention.CONTEXT in plan }
        val external = externalCandidates.firstOrNull {
            (if (it.kind == BulletinKind.WEATHER) FmIntervention.WEATHER else FmIntervention.NEWS) in plan
        }
        // Start-of-session welcome and clock may pause safely; other periodic content ducks the music.
        val pausePriority = songDue || greetingDue
        val clockOnly = hourDue && !songDue && !greetingDue
        val localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val profile = delivery.select(plan, metadata?.let { contextLoader.snapshot(it).genre?.value }, localHour)
        val bank = personalities.bank(profile)
        val phrasesEnabled = prefs.getBoolean("phrasesEnabled", true)
        val rememberAtPlan = historyAllowed()
        val phraseMemory = if (rememberAtPlan) diversity else privateDiversity
        val selectedPhrases = mutableListOf<FmPhraseUse>()
        fun choose(kind: FmIntervention): String {
            val phrases = bank.entries(kind)
            val rotationKey = personalities.rotationKey(profile, kind)
            val index = phraseIndex(rotationKey, phrases, rememberAtPlan)
            val phrase = phrases[index]
            selectedPhrases += FmPhraseUse(phrase, rotationKey, index, phrases.size)
            return phrase.replace("Mochy DJ", "Mochi DJ")
        }
        val genre = metadata?.let { contextLoader.snapshot(it).genre?.value }
        val artistIdentity = metadata?.artists?.singleOrNull()?.id
        val contextualPrefix = if (songDue && phrasesEnabled && historyAllowed()) continuity.prefix(id.orEmpty(),artistIdentity,genre) else null
        // Keep the opening greeting and explicit Lyra requests concise. The temporal
        // bank replaces an ordinary song lead, never creates a separate announcement.
        val temporal = if (songDue && phrasesEnabled && lyraKind == null && !greetingDue)
            temporalPhrase(profile, localHour, id.orEmpty()) else null
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val reserved = reservedSong?.takeIf { draft ->
            !opening && plan == listOf(FmIntervention.SONG) && lyraKind == null &&
                draft.fromKey != key && draft.matches(id, title, artist, now) &&
                draft.genre == genre && draft.hour == localHour && draft.profile == profile &&
                draft.remember == rememberAtPlan && draft.phrasesEnabled == phrasesEnabled &&
                draft.temporal == temporal && draft.contextual == contextualPrefix &&
                // Only keep a normal selection if the shuffle/freshness policy still
                // picks it; intervening consumed phrases may legitimately invalidate it.
                (draft.use == null || draft.use.index == phraseIndex(
                    personalities.rotationKey(profile,FmIntervention.SONG),
                    bank.entries(FmIntervention.SONG),rememberAtPlan))
        }
        val songPhrase = if (songDue && phrasesEnabled && lyraKind == null) {
            if (reserved != null) {
                reserved.use?.let { selectedPhrases += it }
                reserved.phrase
            } else temporal?.phrase ?: contextualPrefix ?: choose(FmIntervention.SONG)
        } else null
        if (songDue && reservedSong?.mediaId == id && reserved == null) cancelStaging()
        val prefix = songPhrase?.trimEnd(':', '.', '…')?.plus(".")
        val lyraTemplates = if (songDue && lyraKind != null) LyraVoiceComposer.templates(profile,lyraKind) else emptyList()
        val lyraKey = "lyra_" + profile.id + "_" + lyraKind?.name
        val lyraIndex = lyraTemplates.takeIf { it.isNotEmpty() }?.let { phraseIndex(lyraKey,it,rememberAtPlan) }
        val lyraTemplate = lyraIndex?.let { lyraTemplates[it] }
        val songText = if (opening) null else if (songDue) lyraTemplate?.let { LyraVoiceComposer.render(it,artist,title) }
            ?: songMessage(songPhrase, title, artist) else null
        val cal = Calendar.getInstance()
        val scheduledDjClock = voiceSession.live && hourDue && prefs.getBoolean("clockAligned", true)
        if (scheduledDjClock) {
            val slot = HourSchedule.clockSlot(cal.timeInMillis, DjVoice.hourInterval(app))
            if (!LyraTimeSync.isSlotValidForDjClock(slot, cal.timeInMillis)) {
                hours.consumed()
                updateStatus("DJ QORE · hora omitida por expiración del minuto")
                return
            }
            cal.timeInMillis = slot
        }
        val shortClock = LyraVoiceComposer.clock(cal.get(Calendar.HOUR).let { if (it == 0) 12 else it },cal.get(Calendar.MINUTE))
        val chosenClockStyle = if (voiceSession.live && hourDue) "minimal"
        else if (hourDue && prefs.getString("lyraClockStyle","adaptive") == "adaptive" &&
            (hours.pendingAge(now) >= 15_000L || stagedHourSlot == HourSchedule.clockSlot(cal.timeInMillis, DjVoice.hourInterval(app)))) "minimal" else LyraVoiceComposer.clockStyle(prefs.getString("lyraClockStyle","adaptive"), lastLyraClockStyle, if (hourDue) kotlin.random.Random.nextInt() else 0)
        val hourText = if (hourDue) when (chosenClockStyle) {
            "expressive" -> FmExpressiveVoice.render(choose(FmIntervention.HOUR), clock = clockMessage(cal))
            "radio" -> "En Mochi DJ, " + shortClock.replaceFirstChar { it.lowercase() }
            else -> shortClock
        } else null
        val greeting = if (greetingDue) {
            val base = LyraVoiceComposer.greeting(cal.get(Calendar.HOUR_OF_DAY))
            if (phrasesEnabled && !opening) FmExpressiveVoice.render(choose(FmIntervention.GREETING), greeting = base.trimEnd('.')) else base
        } else null
        val fact = if (factDue) choose(FmIntervention.FACT) else null
        val bulletinText = external?.let { FmExpressiveVoice.render(choose(if (it.kind == BulletinKind.WEATHER) FmIntervention.WEATHER else FmIntervention.NEWS), data = it.text) }
        val contextText = contextFact?.let { FmExpressiveVoice.render(choose(FmIntervention.CONTEXT), data = it.text) }
        val message = listOfNotNull(greeting, hourText, fact, songText, contextText, bulletinText).joinToString(" ")
        val hourMinute = cal.timeInMillis / 60_000L
        val currentGeneration = generation
        val intentEpoch = transportEpoch
        val speechPlan = FmSpeechPlan(key,currentGeneration,intentEpoch,now,plan.toList())
        val speechDevice = outputDevice()
        speechRouteId = speechDevice?.id
        target = player
        targetMediaId = id
        targetEntryKey = key
        targetTransportEpoch = intentEpoch
        activeIntroEnd = null
        activeDjClock = voiceSession.live && clockOnly
        preparingTransition = allowTransitionPreparation && !activeDjClock
        cancelStaging(keepReservation = reservedSong != null ||
            (hourDue && stagedHourSlot == HourSchedule.clockSlot(cal.timeInMillis, DjVoice.hourInterval(app))))
        scheduler.attempted(plan, now)
        updateStatus(if (external != null) "Preparando boletín · ${external.source}" else if (contextFact != null) "Preparando contexto musical · ${contextFact.source}" else if (hourDue && !songDue) "Preparando anuncio horario…" else "Generando locución…")
        val sessionId = if (opening) {
            pausedDeck = player
            openingFailed = false
            preparingOpening.value = true
            // Preserve the request until the audio actually begins, even after a preparation timeout.
            val selectionId = LyraSpeechRequests.selection(id)
            session.open(title, artist, selectionId).also { openingId = it }
        } else null
        active = scope.launch {
            val clips = mutableListOf<File>()
            var started = false
            var completed = false
            var preparedProgressive: ProgressiveFishStream? = null
            try {
                val split = !hourDue && !factDue && !greetingDue && songDue && songPhrase != null
                // Keep original prefix assets and reuse the title/artist separately, both from Fish.
                val titleDetail = title + if (artist.isBlank()) "." else ", de " + artist + "."
                val plainSong = songDue && !hourDue && !factDue && contextFact == null && external == null
                // Reconstruct older exact hashes for the same title, artist, greeting and current personality.
                val alternatives = if (!opening && plainSong) {
                    val sameSong = if (lyraTemplate != null) lyraTemplates.map { LyraVoiceComposer.render(it,artist,title) }
                        else if (phrasesEnabled) (bank.entries(FmIntervention.SONG) + personalities.temporal.entries(FmTimeBand.fromHour(localHour),profile))
                            .map { it.replace("Mochy DJ","Mochi DJ").trimEnd(':','.','…') + ": " + titleDetail }
                        else emptyList()
                    (sameSong + listOf("Suena $titleDetail","Aquí tienes $titleDetail")).map {
                        listOfNotNull(greeting,it).joinToString(" ")
                    }
                } else emptyList()
                val editorial = lyraKind != null && LyraEditorial.editorial(lyraKind)
                val sessionGreeting = if (sessionId != null &&
                    (greetingPending || lyraKind != LyraSpeechKind.SONG && phrasesEnabled))
                    LyraVoiceComposer.greeting(cal.get(Calendar.HOUR_OF_DAY)) else null
                val script = if (sessionId != null && lyraKind != null) {
                    val fields = FmContextKind.values().filter { prefs.getBoolean(it.prefKey, true) }.toSet()
                    val info = if (metadata != null && editorial && phrasesEnabled) {
                        try {
                            withTimeoutOrNull(1_450L) {
                                contextLoader.opening(metadata, true, FmContextKind.ARTIST in fields, FmContextKind.GENRE in fields)
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    } else null
                    ensureActive()
                    if (currentGeneration != generation || currentKey != key || pausedDeck !== player ||
                        player.currentMediaItem?.mediaId != id || !pauseAllowed(player)) return@launch
                    val snapshot = info?.first ?: FmContextSnapshot(id.orEmpty(), title, artist,
                        album = item.mediaMetadata.albumTitle?.toString()?.let { FmValue(it, "Catálogo") })
                    val variant = prefs.getInt("lyraOpeningVariant", 0)
                    LyraEditorial.opening(id.orEmpty(), if (phrasesEnabled) lyraKind else LyraSpeechKind.SONG,
                        title, artist, profile, snapshot, info?.second, fields, DjVoice.speed(app), variant, sessionGreeting) { factKey ->
                        historyAllowed() && contextMemory.contains(factKey)
                    }.also { result ->
                        session.advance(sessionId, LyraSessionStage.VOICE, result.text, result.fact?.source.orEmpty())
                    }
                } else null
                val speechText = script?.text ?: message
                val safeSubject = if (!opening && plainSong && !greetingDue && temporal == null && contextualPrefix == null && lyraKind == null && historyAllowed())
                    LyraVoiceLibrary.songSubject(id,title,artist) else null
                val libraryGreeting = if (opening) sessionGreeting else greeting
                val fallbackAlternatives = if (opening && plainSong && !editorial) listOf("Aquí tienes $titleDetail","Suena $titleDetail","Abrimos esta sesión con $titleDetail")
                    .map { listOfNotNull(libraryGreeting,it).joinToString(" ") } else emptyList()
                val genericAlternatives = if (plainSong && phrasesEnabled && !opening)
                    LyraVoiceLibrary.generic(profile.id) else emptyList()
                // Do not substitute a verified editorial fact during collection. Offline recovery may use
                // a shorter verified same-song clip instead, and the session transcript follows actual audio.
                val libraryDetail = titleDetail.takeIf { plainSong && !opening }
                val plannedUses = if (opening) emptyList() else selectedPhrases +
                    listOfNotNull(temporal?.let { FmPhraseUse(it.phrase, it.key, it.index, it.size, true) },
                        lyraTemplate?.let { FmPhraseUse(it,lyraKey,lyraIndex ?: -1,lyraTemplates.size) })
                fun songLead(raw: String) = raw.replace("Mochy DJ","Mochi DJ").trimEnd(':','.','…') + ": " + titleDetail
                val currentBand = FmTimeBand.fromHour(localHour)
                val renderedUses = buildList<Pair<String,FmPhraseUse>> {
                    fun addUse(text: String, use: FmPhraseUse) {
                        add(text to use)
                        libraryGreeting?.let { add("$it $text" to use) }
                    }
                    if (plainSong && !opening && phrasesEnabled) {
                        if (lyraTemplate != null) lyraTemplates.forEachIndexed { index, raw ->
                            addUse(LyraVoiceComposer.render(raw,artist,title), FmPhraseUse(raw,lyraKey,index,lyraTemplates.size))
                        } else {
                            val songs = bank.entries(FmIntervention.SONG)
                            songs.forEachIndexed { index, raw -> addUse(songLead(raw),
                                FmPhraseUse(raw,personalities.rotationKey(profile,FmIntervention.SONG),index,songs.size)) }
                            val temporals = personalities.temporal.entries(currentBand,profile)
                            temporals.forEachIndexed { index, raw -> addUse(songLead(raw),
                                FmPhraseUse(raw,personalities.temporal.rotationKey(currentBand,profile),index,temporals.size,true)) }
                        }
                    }
                    if (plainSong) {
                        for (lead in listOf("Suena","Aquí tienes","Abrimos esta sesión con"))
                            addUse("$lead $titleDetail", FmPhraseUse(lead))
                        addUse(titleDetail,FmPhraseUse(""))
                        genericAlternatives.forEach { raw ->
                            addUse(raw,FmPhraseUse(raw))
                            addUse("$raw $titleDetail",FmPhraseUse(raw))
                        }
                    }
                }
                val wrongTimeLeads = if (plainSong) FmTimeBand.values().filter { it != currentBand }
                    .flatMap { band -> FmPersonality.values().flatMap { personalities.temporal.entries(band,it) } }
                    .map { FmPhraseDiversity.normalized(it) }.toSet() else emptySet()
                val knownAlternatives = FmPhraseAlternatives(renderedUses,titleDetail,libraryGreeting,wrongTimeLeads)
                val eligible = phraseMemory.freshness()
                val rank = phraseMemory.rankSnapshot()
                fun equivalent(text: String) = FmPhraseDiversity.normalized(text) == FmPhraseDiversity.normalized(speechText)
                fun cacheUses(text: String): List<FmPhraseUse> = if (equivalent(text)) plannedUses
                    else listOfNotNull(knownAlternatives.resolve(text))
                suspend fun prepareVoice(ignoreCache: Boolean = false) = run {
                    if (generation != currentGeneration || !permitted()) throw CancellationException("Locución invalidada")
                    DjVoice.prepare(app, provider, speechText, prefix.takeIf { split },
                    titleDetail.takeIf { split }, profile, external?.kind == BulletinKind.NEWS, alternatives, opening = opening,
                    ignoreCache = ignoreCache, subject = safeSubject, genericAlternatives = genericAlternatives,
                    fallbackAlternatives = fallbackAlternatives, dynamic = hourDue || external != null,
                    libraryDetail = libraryDetail, greetingFragment = libraryGreeting,
                    cacheEligible = { text -> cacheUses(text).all { eligible(it.template) } },
                    cacheCompatible = { text -> equivalent(text) || knownAlternatives.resolve(text) != null },
                    cacheRank = { text -> cacheUses(text).maxOfOrNull { rank(it.template) } ?: 0 },
                    exactPresentation = songDue || greetingDue || opening)
                }
                var prepared = prepareVoice()
                preparedProgressive = prepared.progressiveStream
                clips += prepared.files
                ensureActive()
                if (generation != currentGeneration) return@launch
                activeVoiceAllowed = { permitted() && DjVoice.preparedAllowed(app, prepared.source, provider) }
                if (sessionId != null) session.advance(sessionId, LyraSessionStage.READY,
                    prepared.spokenText ?: speechText, if (prepared.spokenText != null && prepared.spokenText != speechText) "" else script?.fact?.source.orEmpty())
                var voiceSource = prepared.source
                var duration: Long? = null
                var speechBudget = 20_000L
                ensureActive()
                val djLiveClock = voiceSession.live && clockOnly
                fun sameTrack() = generation == currentGeneration && transportEpoch == intentEpoch &&
                    (if (djLiveClock) ownsDjClock() && clockPlaybackIntent
                     else currentKey == key && player.currentMediaItem?.mediaId == id) &&
                    SpeechRouteGuard.matches(speechDevice?.id, outputDevice()?.id)
                if (preparingTransition) {
                    val ready = withTimeoutOrNull(25_000L) {
                        while (sameTrack() && player.playWhenReady && lastBlocked == "Esperando transición") delay(100L)
                        sameTrack() && player.isPlaying && lastBlocked == null
                    } ?: false
                    preparingTransition = false
                    if (!ready) return@launch
                }
                fun fitsIntro(): Boolean {
                    val length = duration ?: return false
                    val timedFit = intro.end?.let { boundary ->
                        SmartIntroWindow.fits(boundary, player.currentPosition, length, player.playbackParameters.speed,
                            DjVoice.attack(app).toLong() + DjVoice.release(app).toLong()) } == true
                    return FmLyraReliability.introFits(mode, timedFit,
                        if (mode == "adaptive") acousticWindow(length) else null, player.currentPosition)
                }
                fun valid() = sameTrack() && lastBlocked == null && permitted() && DjVoice.preparedAllowed(app, prepared.source, provider) &&
                    (if (djLiveClock) clockPlaybackIntent else player.isPlaying || (pausedDeck === player && !player.playWhenReady && pauseAllowed(player)))
                // Explicit owned sessions wait for the bounded provider/decoder
                // deadlines, not the ordinary musical-intervention age limit.
                fun planValid() = opening || (djLiveClock && sameTrack()) || speechPlan.valid(currentKey,generation,transportEpoch,SystemClock.elapsedRealtime())
                if (!planValid() || !valid() || DjVoice.provider(app) != provider) return@launch
                fun resumeOwned(): Boolean {
                    val owned = pausedDeck === player
                    if (!owned) return false
                    if (FmAdaptivePolicy.canResume(owned, currentKey == key && player.currentMediaItem?.mediaId == id,
                        generation == currentGeneration && transportEpoch == intentEpoch,
                        SpeechRouteGuard.matches(speechDevice?.id, outputDevice()?.id),
                        resumable(player, opening),
                        lastBlocked != null || !pauseAllowed(player))) {
                        pausedDeck = null
                        player.play()
                        return true
                    }
                    return false
                }
                // Lyra Time Sync: in normal mode regenerate once across a minute boundary;
                // in DJ QORE Clock Only (P06-A03), strictly discard if the target minute expired.
                var activeHourMinute = hourMinute
                var clockRefreshes = 0
                if (hourDue && voiceSession.live && !LyraTimeSync.isSlotValidForDjClock(activeHourMinute * 60_000L, System.currentTimeMillis())) {
                    updateStatus("DJ QORE · hora omitida por expiración del minuto")
                    hours.consumed()
                    return@launch
                }
                if (hourDue && !voiceSession.live && LyraTimeSync.shouldRegenerateClock(activeHourMinute, System.currentTimeMillis(), hours.pending(SystemClock.elapsedRealtime()), clockRefreshes)) {
                    val freshWall = System.currentTimeMillis()
                    val freshShort = LyraTimeSync.shortClockFor(freshWall)
                    val freshHourText = when (chosenClockStyle) {
                        "expressive" -> FmExpressiveVoice.render(choose(FmIntervention.HOUR), clock = clockMessage(Calendar.getInstance().apply { timeInMillis = freshWall }))
                        "radio" -> "En Mochi DJ, " + freshShort.replaceFirstChar { it.lowercase() }
                        else -> freshShort
                    }
                    val refreshedMessage = listOfNotNull(greeting, freshHourText, fact, songText, contextText, bulletinText).joinToString(" ")
                    runCatching { prepared.progressiveStream?.close() }
                    updateStatus("Actualizando anuncio horario…")
                    prepared = DjVoice.prepare(app, provider, refreshedMessage, personality = profile, opening = opening, dynamic = true, exactPresentation = songDue || greetingDue)
                    preparedProgressive = prepared.progressiveStream
                    clips += prepared.files
                    voiceSource = prepared.source
                    activeVoiceAllowed = { permitted() && DjVoice.preparedAllowed(app, prepared.source, provider) }
                    activeHourMinute = freshWall / 60_000L
                    clockRefreshes++
                    ensureActive()
                    if (generation != currentGeneration || !valid()) return@launch
                }
                // A stale time announcement is never played after a slow response.
                if (hourDue && (!hours.pending(SystemClock.elapsedRealtime()) || !LyraTimeSync.isMinuteCurrent(activeHourMinute, System.currentTimeMillis()))) return@launch
                if (factDue && !facts.pending(SystemClock.elapsedRealtime())) return@launch
                if (contextFact != null && !contextSchedule.pending(SystemClock.elapsedRealtime())) return@launch
                if (external != null && !bulletins.valid(external, SystemClock.elapsedRealtime(), System.currentTimeMillis())) return@launch
                fun validatePendingSpeech(checkClockWindow: Boolean = true) {
                    if (songDue && !started && !inAnnouncementWindow()) {
                        updateStatus("FM · anuncio fuera de la ventana de inicio")
                        throw CancellationException("Song announcement expired")
                    }
                    // Reserve decoder/AudioTrack startup time as well as the release. A due hour
                    // remains pending when the final measured clip is too long for this entry (normal mode only).
                    if (clockOnly && checkClockWindow && !voiceSession.live && !started &&
                        !speechFitsWindow(speechBudget + FmLyraReliability.ClockStartupReserveMs, DjVoice.attack(app).toLong())) {
                        updateStatus("Hora pendiente · esperando ventana antes de la transición")
                        throw CancellationException("Hora aplazada por transición")
                    }
                    if (hourDue && !started) {
                        val minuteCurrent = LyraTimeSync.isMinuteCurrent(activeHourMinute, System.currentTimeMillis())
                        if (!hours.pending(SystemClock.elapsedRealtime()) || !minuteCurrent || !prefs.getBoolean("time", false)) {
                            if (voiceSession.live && !minuteCurrent) hours.consumed()
                            throw CancellationException("Stale hour")
                        }
                    }
                    if (factDue && !started && !facts.pending(SystemClock.elapsedRealtime())) throw CancellationException("Stale fact")
                    if (contextFact != null && !started && (!contextSchedule.pending(SystemClock.elapsedRealtime()) || !prefs.getBoolean("fmContext", false) || !prefs.getBoolean(contextFact.kind.prefKey, true))) throw CancellationException("Stale or disabled context")
                    if (external != null && !started && (!bulletins.valid(external, SystemClock.elapsedRealtime(), System.currentTimeMillis()) || (provider == "fish" && !prefs.getBoolean("fishBulletins", true)))) throw CancellationException("Stale bulletin")
                    if (!started && temporal != null && (FmTimeBand.fromHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) != temporal.band ||
                        !prefs.getBoolean("phrasesEnabled", true))) throw CancellationException("Stale temporal announcement")
                    if (!started && ((greetingDue && !prefs.getBoolean("fmGreeting", false)) || (factDue && !prefs.getBoolean("fmFacts", false)))) throw CancellationException("FM feature disabled")
                }
                suspend fun playPrepared() {
                    if (!valid()) throw CancellationException("Locución invalidada")
                    DjVoice.playAll(app, prepared.files, preferredDevice = speechDevice, masterGain = masterGain,
                    bindOutput = { speechOutput = it },
                    timeOpening = opening && editorial && phrasesEnabled, confirmSignalPosition = true,
                    progressiveStream = prepared.progressiveStream, onReady = { measured ->
                        duration = measured
                        speechBudget = measured ?: 20_000L
                    }, beforeStart = {
                        if (!valid() || (!started && !planValid()))
                            throw CancellationException("Track changed or speech plan expired")
                        // Revalidate before the first fade, not just after it, to avoid audible dips for stale announcements.
                        validatePendingSpeech()
                        val fits = fitsIntro()
                        if (!started && !djLiveClock && introEnabled && mode == "intro" && !fits) throw CancellationException("Intro too short")
                        val pause = opening || introEnabled && FmAdaptivePolicy.shouldPause(mode, pausePriority, fits, pauseAllowed(player), duration)
                        if (!started) activeIntroEnd = if (!pause && !djLiveClock && introEnabled && fits && mode != "overlay" && (pausePriority || mode == "intro")) intro.end else null
                        val canUseOwnedPause = opening || pausedDeck === player || !started && pause
                        if (!djLiveClock && !canUseOwnedPause && !speechFitsWindow(speechBudget, DjVoice.attack(app).toLong())) {
                            updateStatus("FM · locución aplazada por transición")
                            throw CancellationException("Insufficient speech window")
                        }
                        if (!started && activeIntroEnd != null && !fitsIntro()) {
                            if (mode == "intro") throw CancellationException("Intro too short")
                            // Adaptive mode uses an owned pause or normal ducking when the intro no longer fits.
                            activeIntroEnd = null
                        }
                        if (!clockOnly && !started && !opening && pausedDeck !== player) {
                            val pauseNow = pause || (introEnabled && mode == "adaptive" && pausePriority && !fitsIntro() &&
                                FmAdaptivePolicy.shouldPause(mode, pausePriority, false, pauseAllowed(player), duration))
                            if (pauseNow && pauseAllowed(player)) {
                                ramp(0f, DjVoice.attack(app))
                                if (!valid() || !pauseAllowed(player)) throw CancellationException("Pause not safe")
                                pausedDeck = player
                                activeIntroEnd = null
                                player.pause()
                            }
                        }
                        if (!valid()) throw CancellationException("Track changed")
                        if (!djLiveClock && pausedDeck !== player && !speechFitsWindow(speechBudget, 0L)) {
                            updateStatus("FM · locución aplazada por transición")
                            throw CancellationException("Insufficient speech window")
                        }
                        activeIntroEnd?.let {
                            if (SmartIntroWindow.stop(it, player.currentPosition)) {
                                if (mode == "intro") throw CancellationException("Intro ended")
                                activeIntroEnd = null
                            }
                        }
                        // Attack was already included in the measured clock budget above.
                        // Unlike a regular pre-roll, the clock must not attenuate music before voice starts.
                        validatePendingSpeech(checkClockWindow = false)
                    }, onStart = { remaining ->
                        if (!valid() || !planValid()) throw CancellationException("Locución invalidada")
                        validatePendingSpeech(checkClockWindow = false)
                        if (!started) {
                            if (clockOnly && !djLiveClock) {
                                if (!speechFitsWindow(remaining ?: speechBudget, FmLyraReliability.clockAttackMs(DjVoice.attack(app)).toLong())) {
                                    updateStatus("Hora pendiente · esperando ventana antes de la transición")
                                    throw CancellationException("Hora aplazada al comenzar la voz")
                                }
                            }
                            started = true
                            // Never retry an already audible DJ clock merely because a natural deck was promoted.
                            if (djLiveClock && hourDue) hours.consumed()
                            if (sessionId != null) {
                                preparingOpening.value = false
                                session.advance(sessionId, LyraSessionStage.SPEAKING)
                            }
                            speechInProgress = true
                            prefs.edit().putString("fmSpeechRoute", speechDevice?.productName?.toString()?.take(80) ?: "Ruta multimedia de Android").apply()
                            DjVoice.recordAudibleProvider(app, voiceSource)
                            if (songDue) {
                                val audibleAt = SystemClock.elapsedRealtime()
                                // Record only measured onset and current playback position.
                                prefs.edit().putLong("fmAnnouncementLatencyMs", (audibleAt - now).coerceAtLeast(0L))
                                    .putLong("fmAnnouncementPositionMs", player.currentPosition.coerceAtLeast(0L)).apply()
                            }
                            updateStatus(if (hourDue && !songDue) "Anunciando hora" else "Reproduciendo locución")
                            // Only an advancing, non-silent voice opens the duck. A failed
                            // decoder or delayed/silent prefix cannot dip the music on its own.
                            if (pausedDeck !== player) {
                                ramp(DjVoice.musicGain(DjVoice.musicPercent(app)),
                                    FmLyraReliability.clockAttackMs(DjVoice.attack(app))) { valid() }
                                if (!valid()) throw CancellationException("Track changed during voice onset")
                            }
                        }
                    })
                }
                try {
                    playPrepared()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (prepared.progressiveStream != null || !FmLyraReliability.canRetryUnheard(started, sameTrack(), valid(), voiceSource.startsWith("Fish", ignoreCase = true))) throw e
                    if (pausedDeck !== player) volume(1f)
                    if (e is DjVoice.SpeechOutputFailure && e.corruptClip) {
                        DjVoice.invalidateSilentCache(app, prepared)
                        prepared = prepareVoice(ignoreCache = true)
                        preparedProgressive = prepared.progressiveStream
                        if (sessionId != null) session.updateReadySpeech(sessionId, prepared.spokenText ?: speechText,
                            if (prepared.spokenText != null && prepared.spokenText != speechText) "" else script?.fact?.source.orEmpty())
                        clips += prepared.files
                        voiceSource = prepared.source
                    }
                    if (!valid()) throw CancellationException("Track changed before voice retry")
                    playPrepared()
                }
                ensureActive()
                if (generation != currentGeneration || !sameTrack()) return@launch
                completed = true
                if (songDue) {
                    if (lyraKind != null && sessionId == null) LyraSpeechRequests.consume(id)
                    gate.completed(SystemClock.elapsedRealtime())
                    if (reservedSong?.mediaId == id) cancelStaging()
                    temporalCadence.consumed(cacheUses(prepared.spokenText ?: speechText).any { it.temporal })
                    if (historyAllowed()) continuity.consumed(id.orEmpty(),artistIdentity,genre) else continuity.reset()
                }
                delivery.consumed(profile)
                val spokenUses = cacheUses(prepared.spokenText ?: speechText)
                val remember = rememberAtPlan && historyAllowed()
                val actualRotation = if (remember) rotation else privateRotation
                val actualMemory = if (remember) diversity else privateDiversity
                spokenUses.forEach { use -> use.key?.let { actualRotation.consume(it,use.size,use.index) } }
                actualMemory.consumeAll(spokenUses.map { it.template })
                prefs.edit().putString("fmActivePersonality",profile.label).apply()
                if (factDue) facts.consumed()
                if (greetingDue || sessionGreeting != null) intelligence.consumeGreeting()
                if (external != null) bulletins.consume(external)
                if (sessionId != null && started && editorial && (prepared.spokenText == null || prepared.spokenText == speechText)) {
                    prefs.edit().putInt("lyraOpeningVariant", 1 - (prefs.getInt("lyraOpeningVariant", 0) and 1)).apply()
                    script?.fact?.let {
                        contextEngine.consume(it)
                        contextLoader.consumeArtistFact(it)
                    }
                }
                // Mark the clock announcement consumed only when the whole clip finished.
                if (hourDue) { if (!djLiveClock) hours.consumed(); lastLyraClockStyle = chosenClockStyle }
                if (contextFact != null) { contextSchedule.consumed(); contextEngine.consume(contextFact); contextLoader.consumeArtistFact(contextFact) }
                speechInProgress = false
                // Resume owned pauses at the current user gain, never a stale zero gain.
                val resumedOpening = if (pausedDeck === player) {
                    volume(1f)
                    resumeOwned()
                } else {
                    ramp(1f, DjVoice.release(app))
                    false
                }
                if (sessionId != null && started && resumedOpening && sameTrack()) {
                    LyraSpeechRequests.consume(id)
                    session.complete(sessionId, id.orEmpty())
                } else if (sessionId != null && !resumedOpening) {
                    holdOpeningFailure(sessionId, "Voz reproducida · salida musical no disponible")
                    return@launch
                }
                updateStatus(if (external != null) "Boletín anunciado · ${external.source}" else if (contextFact != null) "Contexto musical anunciado · ${contextFact.source}" else if (songDue) "Canción anunciada" else if (hourDue) "Hora anunciada" else "Intervención FM reproducida")
                prefs.edit().putString("lastStatus", "Última locución reproducida").apply()
            } catch (e: TimeoutCancellationException) {
                if (generation == currentGeneration && !completed) {
                    if (sessionId != null) holdOpeningFailure(sessionId, "Tiempo de espera de locución agotado")
                    if (songDue) gate.failed(SystemClock.elapsedRealtime())
                    if (hourDue) hours.failed(SystemClock.elapsedRealtime())
                    if (factDue) facts.failed(SystemClock.elapsedRealtime())
                    if (greetingDue) intelligence.failGreeting(SystemClock.elapsedRealtime())
                    if (contextFact != null) contextSchedule.failed(SystemClock.elapsedRealtime())
                    if (external != null) bulletins.failed(external, SystemClock.elapsedRealtime())
                    if (sessionId == null) updateStatus("Tiempo de espera de locución agotado")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == currentGeneration && !completed) {
                    val failedAt = SystemClock.elapsedRealtime()
                    val failure = e as? DjVoice.SpeechOutputFailure
                    val retry = failure?.retryAtElapsed
                    if (failure?.attempted == false && retry != null) {
                        if (songDue) gate.deferUntil(retry)
                        if (greetingDue) intelligence.deferGreetingUntil(retry)
                        if (hourDue) hours.deferUntil(retry)
                        if (factDue) facts.deferUntil(retry)
                        if (contextFact != null) contextSchedule.deferUntil(retry)
                    } else {
                        if (songDue) gate.failed(failedAt, retry)
                        if (hourDue) hours.failed(failedAt, retry)
                        if (factDue) facts.failed(failedAt, retry)
                        if (greetingDue) intelligence.failGreeting(failedAt, retry)
                        if (contextFact != null) contextSchedule.failed(failedAt, retry)
                        if (external != null) bulletins.failed(external, failedAt)
                    }
                }
                val reason = (e as? DjVoice.SpeechOutputFailure)?.diagnostic ?: e.javaClass.simpleName
                if (generation == currentGeneration) {
                    if (sessionId != null) holdOpeningFailure(sessionId, "Salida de voz: " + reason)
                    else {
                        prefs.edit().putString("fmVoiceDiagnostic", "Salida de voz: " + reason).apply()
                        updateStatus("Error de locución: " + reason)
                    }
                }
            } finally {
                runCatching { preparedProgressive?.close() }
                clips.forEach { runCatching { DjVoice.removeTemporary(app,it) } }
                // A cancelled network operation may finish after a different deck took ownership.
                if (generation == currentGeneration) {
                    // Keep a failed explicit session paused; only completion,
                    // continue, retry or cancel may release the owned state.
                    if (opening && (!completed || openingFailed) && sessionId != null && pausedDeck === player) {
                        if (!openingFailed) holdOpeningFailure(sessionId, "Locución interrumpida antes de completarse")
                        if (songDue) gate.interrupted(SystemClock.elapsedRealtime())
                        scheduler.attempted(plan, SystemClock.elapsedRealtime())
                        preparingTransition = false
                        activeIntroEnd = null
                    } else {
                        if (opening) closeOpening()
                        speechInProgress = false
                        volume(1f)
                        if (completed) scheduler.finished(plan,SystemClock.elapsedRealtime())
                        else scheduler.attempted(plan,SystemClock.elapsedRealtime())
                        if (pausedDeck === player) {
                            pausedDeck = null
                            if (FmAdaptivePolicy.canResume(true, currentKey == key && player.currentMediaItem?.mediaId == id,
                                generation == currentGeneration && transportEpoch == intentEpoch,
                                SpeechRouteGuard.matches(speechDevice?.id, outputDevice()?.id),
                                resumable(player, opening),
                                lastBlocked != null || !pauseAllowed(player))) runCatching { player.play() }
                        }
                        preparingTransition = false
                        activeVoiceAllowed = null
                        activeDjClock = false
                        target = null
                        targetMediaId = null
                        targetEntryKey = null
                        targetTransportEpoch = -1L
                        speechRouteId = null
                        activeIntroEnd = null
                    }
                }
            }
        }
    }
    private fun clockMessage(cal: Calendar): String {
        val hour = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val minute = cal.get(Calendar.MINUTE)
        val part = when (cal.get(Calendar.HOUR_OF_DAY)) { in 0..5 -> "de la madrugada"; in 6..11 -> "de la mañana"; in 12..18 -> "de la tarde"; else -> "de la noche" }
        val time = "$hour" + (if (minute == 0) " en punto" else " y $minute") + " " + part
        return (if (hour == 1) "Es la " else "Son las ") + time + "."
    }
    private fun cancel() {
        activeDjClock = false
        replyActive = false
        activeVoiceAllowed = null
        closeOpening()
        target = null
        targetMediaId = null
        targetEntryKey = null
        targetTransportEpoch = -1L
        speechRouteId = null
        activeIntroEnd = null
        speechInProgress = false
        pausedDeck = null
        preparingTransition = false
        val old = active
        active = null
        // Job cancellation alone may reach the Main dispatcher after the next PCM buffer.
        speechOutput?.let { voice -> runCatching { voice.volume = 0f; voice.stop() } }
        speechOutput = null
        old?.cancel()
        if (musicMultiplier != 1f) volume(1f)
    }
    fun close() { cancelForTransport(discardReplies = true); scheduler.reset(); intro.clear(); bulletins.close(); contextLoader.clear(); contextEngine.reset(); cancel(); scope.cancel() }
}

