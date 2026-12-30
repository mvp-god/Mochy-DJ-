package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.SystemClock
import androidx.media3.common.MediaItem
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
internal class RadioDj(context: Context, database: MusicDatabase, private val outputDevice: () -> AudioDeviceInfo?, private val pauseAllowed: (ExoPlayer) -> Boolean, private val masterGain: () -> Float = { 1f }, private val transitionBoundaryMs: (ExoPlayer) -> Long? = { null }, private val historyAllowed: () -> Boolean = { true }, private val session: LyraSession = LyraSession(), private val nativeVoiceWindow: (ExoPlayer, Long, Long) -> Boolean? = { _, _, _ -> null },
    private val editorialEvidence: (MediaItem) -> Set<String> = { emptySet() },
    private val editorialMood: (MediaItem) -> LyraMoodContext = { LyraMoodContext.UNKNOWN },
    private val applyVolume: () -> Unit) {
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
    // Parse the 1.2 MiB asset away from the service main thread. The first
    // playback can start normally and use a minimal truthful fallback while loading.
    private var editorialRotation: LyraEditorialRotation? = null
    private var interactiveRotation: LyraInteractiveRotation? = null
    init {
        scope.launch {
            try {
                val (bank, sidecar, policy) = withContext(Dispatchers.IO) {
                    val parsedBank = app.assets.open(LyraEditorialBank.Asset).bufferedReader().use {
                        LyraEditorialBank.parse(it.readText())
                    }
                    val parsedSidecar = app.assets.open(LyraContextPolicySidecar.Asset).bufferedReader().use {
                        LyraContextPolicySidecar.parse(it.readText())
                    }
                    require(parsedSidecar.entries.keys == parsedBank.byId.keys)
                    val parsedPolicy = app.assets.open(LyraEditorialPolicyV3.Asset).bufferedReader().use {
                        LyraEditorialPolicyV3.parse(it.readText(), parsedBank)
                    }
                    Triple(parsedBank, parsedSidecar, parsedPolicy)
                }
                val migration = withContext(Dispatchers.IO) {
                    app.assets.open(LyraEditorialPolicyV3.MigrationAsset).bufferedReader().use {
                        LyraEditorialPolicyV3.parseMigration(it.readText(), policy)
                    }
                }
                editorialRotation = LyraEditorialRotation(bank,
                    read = { prefs.getString("lyraEditorialV2", null) ?: prefs.getString("lyraEditorialV1", null) },
                    write = { prefs.edit().putString("lyraEditorialV2", it).apply() },
                    sidecar = sidecar, editorialPolicy = policy, migration = migration)
                val interactive = withContext(Dispatchers.IO) {
                    runCatching {
                        app.assets.open(LyraInteractiveBank.Asset).bufferedReader().use {
                            LyraInteractiveBank.parse(it.readText())
                        }
                    }.getOrNull()
                }
                interactive?.let {
                    interactiveRotation = LyraInteractiveRotation(it,
                        read = { prefs.getString("lyraInteractiveV1", null) },
                        write = { saved -> prefs.edit().putString("lyraInteractiveV1", saved).apply() })
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { recordLyraEvent("EDITORIAL_ASSET_FAILED") }
        }
    }
    private data class EditorialUse(val reservation: LyraEditorialReservation, val request: LyraEditorialRequest)
    private var editorialPrivate = false
    private fun requestEditorial(category: String, profile: FmPersonality, hour: Int,
                                 title: String? = null, artist: String? = null, fact: String? = null,
                                 weather: String? = null, evidence: Set<String> = emptySet(),
                                 mood: LyraMoodContext = LyraMoodContext.UNKNOWN,
                                 verifiedGenre: String? = null) =
        LyraEditorialRequest(category, LyraEditorialBank.band(hour), profile.id, evidence,
            title, artist, fact, weather, mood, verifiedGenre)
    private fun reserveEditorial(event: String, request: LyraEditorialRequest, remember: Boolean): EditorialUse? =
        editorialRotation?.reserve(event, request, remember)?.let { EditorialUse(it, request) }
    private fun editorialSong(event: String, profile: FmPersonality, hour: Int,
                              mediaId: String, title: String, artist: String, remember: Boolean, item: MediaItem? = null): EditorialUse? {
        // Special contextual predicates must be supported by real existing playback evidence.
        // A plain title/artist is always available to the general bank; never claim a favorite,
        // energy level, genre or discovery merely because a template requests it.
        val evidence = item?.let(editorialEvidence).orEmpty()
        val mood = item?.let(editorialMood) ?: LyraMoodContext.UNKNOWN
        val genre = item?.metadata?.let { contextLoader.snapshot(it).genre?.value }
        // Persistent audible-song ordinal in LyraEditorialRotation controls the fourth-song slot.
        // Attempt the time-band bank first; unavailable/cancelled/early slots fall back to the normal bank.
        reserveEditorial(event, requestEditorial("temporal", profile, hour, title, artist, evidence = evidence, mood = mood, verifiedGenre = genre), remember)?.let { return it }
        return reserveEditorial(event, requestEditorial("song", profile, hour, title, artist, evidence = evidence, mood = mood, verifiedGenre = genre), remember)
    }
    private fun currentEditorialRequest(use: EditorialUse, hour: Int, item: MediaItem? = null): LyraEditorialRequest {
        val isSongCat = use.request.category in setOf("song", "temporal")
        val evidence = if (item != null && isSongCat) editorialEvidence(item) else use.request.evidence
        val mood = if (item != null && isSongCat) editorialMood(item) else use.request.mood
        val genre = if (item != null && isSongCat) item.metadata?.let { contextLoader.snapshot(it).genre?.value }
            else use.request.verifiedGenre
        return use.request.copy(band = LyraEditorialBank.band(hour), evidence = evidence, mood = mood, verifiedGenre = genre)
    }
    private fun markEditorial(use: EditorialUse) {
        val rotation = editorialRotation ?: return
        if (use.reservation.remember != historyAllowed()) {
            rotation.cancel(use.reservation)
            return
        }
        if (rotation.markAudible(use.reservation)) {
            val progress = rotation.progress(use.request, use.reservation.remember)
            if (historyAllowed() && use.reservation.remember)
                prefs.edit().putString("lyraProgress_" + use.request.category,
                    "${progress.heard}/${progress.eligible};pending=${progress.pending};remaining=${progress.remaining}").apply()
        }
    }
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
    private var currentSongDispatchKey: String? = null
    private var active: Job? = null
    private var stageJob: Job? = null
    private var clockStageJob: Job? = null
    private var activeClock = false
    private var activePriority = false
    private var clockPlaybackIntent = false
    private var nextClockStageAttemptAt = 0L
    fun ownsClock(): Boolean = activeClock
    private var reservedSong: SongDraft? = null
    private var reservedClock: ClockDraft? = null
    private var confirmedUpcoming: Upcoming? = null
    private var confirmationManagedByService = false
    private var entryAudibleAt: Long? = null
    private var normalHandoffReleaseAt: Long? = null
    private var lastUnheardEntry: String? = null
    private var restoreNormalVoice = false
    private var restoredEntry: String? = null
    private var restoreUntil = 0L
    @Volatile private var lastPreloadCause: String = "idle"
    internal fun lastPreloadDiagnostic(): String = lastPreloadCause

    private data class Upcoming(val fromKey: String?, val item: MediaItem, val remainingMs: Long?, val confirmedAt: Long)
    private data class SongDraft(
        val fromKey: String, val mediaId: String, val title: String, val artist: String,
        val profile: FmPersonality, val remember: Boolean, val voice: DjVoice.StagePreferences,
        val phrasesEnabled: Boolean, val intervalMs: Long, val phrase: String?, val temporal: TemporalChoice?, val use: FmPhraseUse?,
        val editorial: EditorialUse? = null, val exactMessage: String,
        val dispatchKey: String = "song:$fromKey->$mediaId",
        @Volatile var networkDispatched: Boolean = false,
        var result: DjVoice.StageResult? = null,
    ) {
        fun matches(id: String?, title: String, artist: String) =
            mediaId == id && this.title == title && this.artist == artist
    }

    private data class ClockDraft(
        val slot: Long, val zone: String, val interval: Int, val requestedStyle: String,
        val style: String, val profile: FmPersonality, val message: String, val use: FmPhraseUse?,
        val voice: DjVoice.StagePreferences, val remember: Boolean,
        val dispatchKey: String = "clock:$slot",
        @Volatile var networkDispatched: Boolean = false,
        var result: DjVoice.StageResult? = null,
    )

    fun confirmUpcoming(entryId: String?, item: MediaItem?, remainingMs: Long?) {
        confirmationManagedByService = true
        confirmedUpcoming = item?.let {
            val previous = confirmedUpcoming?.takeIf { it.fromKey == entryId && it.item == item }
            Upcoming(entryId, item, remainingMs, previous?.confirmedAt ?: SystemClock.elapsedRealtime())
        }
    }

    fun setDjLive(active: Boolean) {
        voiceSession.setLive(active) {
            explicitPause = null
            explicitResume = null
            if (active) LyraSpeechRequests.consume(targetMediaId)
            restoreNormalVoice = !active
            if (!active) { gate.restoreAfterDj(); intelligence.restoreAfterDj() }
            restoredEntry = null
            restoreUntil = 0L
            if (activeClock) cancelStaging()
            else invalidateVoice(includeClock = false)
            updateStatus(if (active) "DJ QORE · solo hora si está habilitada" else "Lyra · recuperando la pista actual")
        }
    }

    private fun cancelStaging(keepReservation: Boolean = false, includeClock: Boolean = false) {
        if (!keepReservation) {
            stageJob?.cancel()
            stageJob = null
            reservedSong?.editorial?.let { editorialRotation?.cancel(it.reservation) }
            reservedSong = null
            DjVoice.clearStage()
        }
        if (includeClock) {
            clockStageJob?.cancel()
            clockStageJob = null
            reservedClock = null
            nextClockStageAttemptAt = 0L
            DjVoice.clearClockStage()
        }
    }

    private fun stageConfirmedSong(player: ExoPlayer, key: String, now: Long, startNew: Boolean) {
        val upcoming = if (confirmationManagedByService) confirmedUpcoming?.takeIf { it.fromKey == key }
        else player.nextMediaItemIndex.takeIf { it in 0 until player.mediaItemCount && it != player.currentMediaItemIndex }
            ?.let { Upcoming(key, player.getMediaItemAt(it), null, now) }
        val item = upcoming?.item
        val title = item?.mediaMetadata?.title?.toString()?.trim().orEmpty()
        val artist = item?.mediaMetadata?.artist?.toString().orEmpty()
        val voice = DjVoice.stagePreferences(app)
        val remember = historyAllowed()
        val phrases = prefs.getBoolean("phrasesEnabled", true)
        val allowed = openingEnabled() && prefs.getBoolean("announceSongs", true) && DjVoice.provider(app) == "fish" &&
            (!prefs.getBoolean("fmGreeting", false) || intelligence.wasGreeted())
        val intervalMs = prefs.getInt("interval", 0).coerceIn(0, 60) * 60_000L
        val predictedArrival = now + (upcoming?.remainingMs ?: 0L).coerceIn(0L, 24 * 60 * 60_000L)
        reservedSong?.let { draft ->
            val matchesVoice = allowed && draft.voice == voice && draft.remember == remember &&
                draft.phrasesEnabled == phrases && draft.intervalMs == intervalMs
            // Once B is current, its reservation is owned by the title job.
            if (matchesVoice && (draft.fromKey == key && draft.matches(item?.mediaId, title, artist) ||
                    draft.fromKey != key && draft.mediaId == player.currentMediaItem?.mediaId)) return
            cancelStaging()
            lastPreloadCause = "selection_or_voice_changed"
        }
        if (!startNew || !allowed || item == null || item.mediaId.isBlank() || title.isBlank() ||
            !gate.intervalElapsed(predictedArrival, intervalMs) || LyraSpeechRequests.peek(item.mediaId) != null) return
        val metadata = item.metadata
        val genre = metadata?.let { contextLoader.snapshot(it).genre?.value }
        val hour = Calendar.getInstance().apply {
            timeInMillis += (upcoming?.remainingMs ?: 0L).coerceIn(0L, 24 * 60 * 60_000L)
        }.get(Calendar.HOUR_OF_DAY)
        val profile = delivery.select(listOf(FmIntervention.SONG), genre, hour)
        val longMeta = LyraFishDispatchPolicy.isLongMetadata(title, artist)
        val selection = if (phrases && !longMeta) editorialSong("next:$key:${item.mediaId}", profile, hour,
            item.mediaId, title, artist, remember, item) else null
        val exactMessage = selection?.reservation?.spokenText
            ?: if (longMeta) LyraFishDispatchPolicy.minimalLongTitlePresentation(title, artist, item.mediaId.hashCode())
            else songMessage(null, title, artist)
        val draft = SongDraft(key, item.mediaId, title, artist, profile, remember, voice, phrases, intervalMs,
            null, null, null, selection, exactMessage)
        reservedSong = draft
        lastPreloadCause = "preparing"
        prefs.edit().putLong("fmSongConfirmedAt", upcoming?.confirmedAt ?: now)
            .putString("fmSongStageState", "PREPARING").remove("fmSongPreparedAt").apply()
        stageJob = scope.launch {
            val timeout = FmSessionSyncPolicy.adaptiveLatencyBudgetMs(DjVoice.recentFishLatencies())
            val message = draft.exactMessage
            // A confirmed exact clip may continue across promotion. A competing
            // clock or foreground request is a bounded queue wait, not a failed POST.
            val result = withTimeoutOrNull(timeout + LyraTimeSync.MaxPrestageLeadMs) {
                var state = DjVoice.StageResult.BUSY
                while (state == DjVoice.StageResult.BUSY) {
                    if (clockStageJob?.isActive != true)
                        state = DjVoice.stageUpcoming(app, message, profile, voice, remember, timeout,
                            editorialDirection = draft.editorial?.reservation?.phrase?.emotion, freshEditorial = draft.editorial != null,
                            eventDispatchKey = draft.dispatchKey, onNetworkDispatched = { draft.networkDispatched = true })
                    if (state == DjVoice.StageResult.BUSY) delay(150L)
                }
                state
            } ?: DjVoice.StageResult.BUSY
            if (reservedSong === draft) {
                draft.result = result
                lastPreloadCause = result.name.lowercase(java.util.Locale.ROOT)
                prefs.edit().putString("fmSongStageState", result.name).apply {
                    if (result == DjVoice.StageResult.READY) putLong("fmSongPreparedAt", SystemClock.elapsedRealtime())
                    else remove("fmSongPreparedAt")
                }.apply()
            }
        }
    }

    private fun clearClockReservation() {
        clockStageJob?.cancel()
        clockStageJob = null
        reservedClock = null
        nextClockStageAttemptAt = 0L
        DjVoice.clearClockStage()
    }

    private fun clockStylePreference() = "minimal"

    private fun makeClockDraft(wall: Long, interval: Int, preference: String): ClockDraft {
        val cal = Calendar.getInstance().apply { timeInMillis = wall }
        val profile = delivery.select(listOf(FmIntervention.HOUR), null, cal.get(Calendar.HOUR_OF_DAY))
        return ClockDraft(wall, cal.timeZone.id, interval, preference, "minimal", profile,
            LyraTimeSync.shortClockFor(wall), null, DjVoice.stagePreferences(app), historyAllowed())
    }

    private fun clockReservationMatches(draft: ClockDraft, interval: Int, preference: String) =
        draft.interval == interval && draft.zone == java.util.TimeZone.getDefault().id &&
            (draft.requestedStyle == preference || draft.style == "minimal" && preference in setOf("adaptive", "minimal")) &&
            draft.voice == DjVoice.stagePreferences(app) && draft.remember == historyAllowed()

    private fun stageClock(wall: Long, now: Long, interval: Int) {
        if (DjVoice.provider(app) != "fish") {
            if (reservedClock != null) clearClockReservation()
            return
        }
        val preference = clockStylePreference()
        val lead = LyraTimeSync.adaptiveClockPrestageLeadMs(DjVoice.recentFishLatencies(), voiceSession.live)
        val nextSlot = LyraTimeSync.upcomingHourWallMs(wall, interval, true, lead)
        reservedClock?.let { draft ->
            if (!clockReservationMatches(draft, interval, preference) ||
                !LyraTimeSync.isSlotValidForDjClock(draft.slot, wall) && draft.slot != nextSlot)
                clearClockReservation()
        }
        if (nextSlot == null || now < nextClockStageAttemptAt || clockStageJob?.isActive == true) return
        val draft = reservedClock ?: makeClockDraft(nextSlot, interval, preference).also { reservedClock = it }
        if (draft.slot != nextSlot || draft.result != null) return
        nextClockStageAttemptAt = now + 1_000L
        prefs.edit().putString("fmClockStageState", "PREPARING").remove("fmClockPreparedAt").apply()
        clockStageJob = scope.launch {
            val timeout = FmSessionSyncPolicy.adaptiveLatencyBudgetMs(DjVoice.recentFishLatencies())
            var result = DjVoice.StageResult.BUSY
            // A busy provider loses neither the reservation nor the next slot.
            // Do not issue another POST after the first actual request.
            while (result == DjVoice.StageResult.BUSY && System.currentTimeMillis() < nextSlot) {
                result = DjVoice.stageUpcoming(app, draft.message, draft.profile, draft.voice, draft.remember,
                    minOf(timeout, nextSlot - System.currentTimeMillis()), isClock = true, editorialDirection = "neutral",
                    eventDispatchKey = draft.dispatchKey, onNetworkDispatched = { draft.networkDispatched = true })
                if (result == DjVoice.StageResult.BUSY) delay(150L)
            }
            if (reservedClock === draft) {
                draft.result = result
                prefs.edit().putString("fmClockStageState", result.name).apply {
                    if (result == DjVoice.StageResult.READY) putLong("fmClockPreparedAt", SystemClock.elapsedRealtime())
                    else remove("fmClockPreparedAt")
                }.apply()
            }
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
        hours.cancelForUserPause()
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
        val replyDispatchTokens = mutableSetOf<Long>()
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
                replyDispatchTokens += prepared.dispatchTokens.values
                clips += prepared.files
                ensureActive()
                if (generation != epoch) throw CancellationException("Respuesta obsoleta")
                activeVoiceAllowed = { openingEnabled() && DjVoice.preparedAllowed(app, prepared.source, provider) }
                if (!valid()) throw CancellationException("Respuesta obsoleta")
                DjVoice.playAll(app, prepared.files, preferredDevice = device, masterGain = masterGain,
                    bindOutput = { speechOutput = it },
                    confirmSignalPosition = true, progressiveStream = prepared.progressiveStream,
                    dispatchTokens = prepared.dispatchTokens,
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
                replyDispatchTokens.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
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
            tick(deck, currentKey, null, opening = true, ordinaryOpening = openingOrdinary, existingOpening = id)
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

    private var openingOrdinary = false
    private fun closeOpening() {
        openingOrdinary = false
        openingId?.let { session.close(it) }
        openingId = null
        preparingOpening.value = false
        openingFailed = false
    }
    fun ownsPause(deck: ExoPlayer) = pausedDeck === deck

    private fun profileAllowsLyra() = qoreAudioProfileOf(PreferencesCache.current(app.dataStore)).allowLyra

    private fun voiceEnabled() = prefs.getBoolean("enabled", false) && profileAllowsLyra()
    fun openingEnabled() = !voiceSession.live && voiceEnabled()

    fun ordinaryWelcomeDue(positionMs: Long, play: Boolean): Boolean {
        val day = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        return LyraPreRoll.ordinaryWelcome(firstArrival,
            scheduler.willStartNewSession(SystemClock.elapsedRealtime(), day),
            prefs.getBoolean("fmGreeting", false), play, positionMs, openingEnabled())
    }

    fun ordinaryWelcomeWanted(deck: ExoPlayer, positionMs: Long, play: Boolean): Boolean =
        ordinaryWelcomeDue(positionMs, play) && pauseAllowed(deck)

    fun openingAllowed(deck: ExoPlayer, positionMs: Long, registered: Boolean = true, play: Boolean = true): Boolean {
        if (!play || !openingEnabled()) return false
        return LyraPreRoll.allowed(registered || ordinaryWelcomeWanted(deck, positionMs, play), play, positionMs,
            FmAdaptivePolicy.mode(prefs.getString("fmIntroMode", "adaptive")), pauseAllowed(deck))
    }

    /** The queue is installed and buffering with playWhenReady=false. Only the
     * existing FM job owns this pause; provider failure waits for user action. */
    fun startOpening(deck: ExoPlayer, entry: String?, ordinary: Boolean = false, existingSession: Long? = null): Boolean {
        if (deck.playWhenReady || !openingAllowed(deck, deck.currentPosition, registered = !ordinary || existingSession != null)) return false
        val id = deck.currentMediaItem?.mediaId
        if (id.isNullOrBlank() || (!ordinary && LyraSpeechRequests.peek(id) == null)) return false
        // Replacing a queue with the same recording can retain its Media3 entry key.
        cancelForTransport()
        skippedKey = null
        gate.reset()
        gate.observe(entry ?: id)
        try {
            tick(deck, entry, null, opening = true, ordinaryOpening = ordinary, existingOpening = existingSession)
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
    fun disableByUser() = invalidateVoice(includeClock = true)

    private fun invalidateVoice(includeClock: Boolean) {
        normalHandoffReleaseAt = null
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
        cancelStaging(includeClock = includeClock)
        cancel()
        if (resume) runCatching { deck?.play() }
    }
    private var transportEpoch = 0L
    fun cancelForTransport(discardReplies: Boolean = false, incomingMediaId: String? = null) {
        if (discardReplies) { replies.clear(); explicitPause = null; explicitResume = null }
        normalHandoffReleaseAt = null
        performanceHandoff.clear()
        // The hour is tied to a live DJ session, not a particular natural song handoff.
        if (activeClock && !incomingMediaId.isNullOrBlank() && !discardReplies) return
        transportEpoch++
        val sameSelection = incomingMediaId == null ||
            FmSessionSyncPolicy.shouldPreserveStagedSynthesis(
                discardReplies = false,
                incomingMediaId = incomingMediaId,
                reservedMediaId = reservedSong?.mediaId,
            )
        cancelStaging(keepReservation = sameSelection)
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

    private fun recordLyraEvent(code: String) {
        // Fixed labels only; no title, artist, provider secrets or speech text.
        val old = prefs.getString("fmRecentEventsV1", "").orEmpty()
            .split(';').filter { it.isNotBlank() }.takeLast(15)
        if (old.lastOrNull() == code) return
        prefs.edit().putString("fmRecentEventsV1", (old + code).joinToString(";")).apply()
    }
    private fun updateStatus(value: String) {
        if (status == value) return
        status = value
        when (value) {
            "Esperando transición", "Fundido de pistas", "Fundido de transporte" -> recordLyraEvent("BLOCK_TRANSITION")
            "Foco de audio no disponible" -> recordLyraEvent("BLOCK_AUDIO_FOCUS")
            "Solo introducciones · esperando ventana instrumental" -> recordLyraEvent("BLOCK_STRICT_INTRO")
            "Salida BitPerfect: mezcla de voz suspendida", "Salida remota (Cast)", "Salida silenciada" -> recordLyraEvent("BLOCK_ROUTE")
            "Ventana instrumental terminada" -> recordLyraEvent("BLOCK_INTRO_ENDED")
        }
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

    fun tick(player: ExoPlayer?, entryId: String?, transportBlock: String?, opening: Boolean = false,
             ordinaryOpening: Boolean = false, existingOpening: Long? = null) {
        if (opening && !openingEnabled()) return
        val item = player?.currentMediaItem
        val id = item?.mediaId
        val key = id?.takeIf { it.isNotBlank() }?.let { entryId?.takeIf(String::isNotBlank) ?: it }
        val now = SystemClock.elapsedRealtime()
        val enabled = voiceEnabled()
        val isPrivate = !historyAllowed()
        if (editorialPrivate != isPrivate) {
            cancelStaging()
            if (editorialPrivate) editorialRotation?.clearPrivate()
            editorialPrivate = isPrivate
        }
        val normal = enabled && !voiceSession.live
        val isTransition = transportBlock == "Esperando transición"
        val djClockMode = enabled && voiceSession.live && prefs.getBoolean("time", false)
        var blocked = FmClockOnlyPolicy.effectiveBlock(djClockMode || activeClock, transportBlock)
        lastBlocked = blocked
        clockPlaybackIntent = enabled && player != null && player.playWhenReady &&
            FmClockOnlyPolicy.effectiveBlock(true, transportBlock) == null &&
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
        val playing = enabled && (player?.isPlaying == true || ownedPause || continuingSpeech || opening ||
            ((djClockMode || activeClock) && clockPlaybackIntent)) && key != null
        // Buffering and an FM-owned pause remain one listening session even
        // when the locutor has been switched off; ENDED/IDLE with a stale play
        // intent does not. A new true session gets its contextual greeting.
        val playbackSession = listeningSession(player, key, opening)
        val clockWall = System.currentTimeMillis()
        val clockEnabled = enabled && prefs.getBoolean("time", false)
        val clockAligned = prefs.getBoolean("clockAligned", true)
        val clockInterval = DjVoice.hourInterval(app)
        val sessionPlaying = playing || (enabled && isTransition && playbackSession)
        val day = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        if (playbackSession && firstArrival && (player?.isPlaying == true || opening)) {
            firstArrival = false
            arrivalKey = key
            arrivalUntil = now + FmLyraReliability.ArrivalWindowMs
        }
        when (scheduler.observePlayback(now, playbackSession, day)) {
            FmSmartScheduler.PlaybackChange.NEW_SESSION -> {
                if (!historyAllowed()) editorialRotation?.clearPrivate()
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
        val hourPending = hours.tick(now, clockWall, enabled && player?.isPlaying == true,
            clockEnabled, clockInterval, clockAligned, keepPending = enabled && playbackSession,
            recoverTransientGap = enabled && !playbackSession && key != null && explicitPause == null &&
                player?.playWhenReady == true &&
                (isTransition || transportBlock == "Fundido de pistas" || player.playbackState == androidx.media3.common.Player.STATE_BUFFERING))
        val dueClockSlot = hours.pendingClockSlot()
        if (dueClockSlot != null && !LyraTimeSync.isSlotValidForDjClock(dueClockSlot, clockWall)) {
            hours.consumed()
            prefs.edit().putString("fmClockOmission", "expired_slot").apply()
            recordLyraEvent("CLOCK_SLOT_EXPIRED")
            updateStatus("Hora omitida por expiración del minuto")
        }
        val clockPendingThisMinute = hourPending && (dueClockSlot == null ||
            LyraTimeSync.isSlotValidForDjClock(dueClockSlot, clockWall))
        val clockWithinDispatch = hours.pendingAge(now) <= LyraTimeSync.ClockDispatchDeadlineMs
        if (!clockWithinDispatch && dueClockSlot != null && !activeClock) {
            hours.consumed()
            prefs.edit().putString("fmClockOmission", "dispatch_deadline").apply()
            recordLyraEvent("CLOCK_DEADLINE")
        }
        val clockDue = clockPendingThisMinute && clockWithinDispatch
        val clockMayUseMix = clockDue && isTransition && hours.pendingAge(now) >= LyraTimeSync.TransitionGraceMs
        if (clockMayUseMix) {
            blocked = null
            lastBlocked = null
        }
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
                    item?.mediaMetadata?.artist?.toString().orEmpty())
            } == true
            cancelStaging(keepReservation = incoming || currentKey == key)
            if (currentKey != key) {
                currentSongDispatchKey = if (incoming) reservedSong?.dispatchKey else "song:$key"
                // Record a missed enabled title before resetting its gate, never retain
                // a media ID in the exported diagnostic. A skipped entry is not a failure.
                if (normal && currentKey != null && currentKey != skippedKey && entryAudibleAt != null &&
                    prefs.getBoolean("announceSongs", true) && !gate.wasAnnounced() &&
                    prefs.getInt("interval", 0) == 0 && lastUnheardEntry != currentKey) {
                    lastUnheardEntry = currentKey
                    recordLyraEvent(if (gate.exhausted()) "SONG_RETRY_EXHAUSTED" else "SONG_WINDOW_MISSED")
                }
                scheduler.trackChanged()
                entryAudibleAt = null
                normalHandoffReleaseAt = null
                intelligence.rearmUnheardOnResume()
            }
            val keepClock = ownsClock() && clockPlaybackIntent
            if (!keepClock) generation++
            currentKey = key
            skippedKey = null
            transitionKey = key.takeIf { (isTransition || transportBlock == "Fundido de pistas") && player?.playWhenReady == true }
            intro.clear()
            gate.observe(key)
            if (keepClock) {
                target = player
                targetMediaId = id
                targetEntryKey = key
            } else cancel()
        }
        if (!isTransition && transportBlock != "Fundido de pistas" && transitionKey != null && transitionKey == key) {
            transitionKey = null
            if (normal && player?.playWhenReady == true) {
                normalHandoffReleaseAt = now
                entryAudibleAt = now
                recordLyraEvent("HANDOFF_RELEASE")
            }
        } else if (!isTransition && transportBlock != "Fundido de pistas") transitionKey = null
        if (entryAudibleAt == null && player?.isPlaying == true) entryAudibleAt = now
        if (restoreNormalVoice && normal && player?.isPlaying == true && key != null) {
            restoreNormalVoice = false
            restoredEntry = key
            restoreUntil = now + FmLyraReliability.ArrivalWindowMs
            gate.rearmUnheardOnResume()
            intelligence.rearmUnheardOnResume()
        }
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
        if (!opening && clockEnabled && clockAligned && playbackSession &&
            FmClockOnlyPolicy.effectiveBlock(true, transportBlock) == null)
            stageClock(clockWall, now, clockInterval)
        else if ((!clockEnabled || !clockAligned) && reservedClock != null) clearClockReservation()
        if (!opening && normal && player != null && key != null)
            stageConfirmedSong(player, key, now, startNew = playbackSession && !playing &&
                FmClockOnlyPolicy.effectiveBlock(true, transportBlock) == null)
        val allowTransitionPreparation = !djClockMode && FmTransitionPolicy.canPrepare(isTransition, transitionKey, key)
        if ((blocked != null && !allowTransitionPreparation) || (!playing && !(allowTransitionPreparation && sessionPlaying) && !(clockMayUseMix && clockPlaybackIntent)) || player == null || item == null || key == null) {
            contextLoader.stop()
            if (active?.isActive == true) {
                if (!speechInProgress) interruptUnheard(now)
                generation++; pausedDeck = null; cancel()
            }
            updateStatus(blocked ?: "Esperando reproducción")
            return
        }
        if (active?.isCompleted == false && !opening && normal) stageConfirmedSong(player, key, now, startNew = true)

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
            if (clockDue && !speechInProgress && !opening && openingId == null && !activeClock &&
                (FmLyraReliability.clockMayPreemptUnheard(activePriority, hours.pendingAge(now)) ||
                    hours.pendingAge(now) >= FmLyraReliability.ClockPreferenceMs)) {
                generation++
                cancel()
                return
            }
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
        fun inAnnouncementWindow(): Boolean {
            val onset = normalHandoffReleaseAt ?: entryAudibleAt
            if (!opening && !allowTransitionPreparation && onset != null &&
                SystemClock.elapsedRealtime() - onset > FmLyraReliability.MaximumAudibleTitleDelayMs) return false
            return (normal && normalHandoffReleaseAt?.let {
            FmLyraReliability.safeHandoffWindow(nowMs = SystemClock.elapsedRealtime(), releasedAtMs = it)
        } == true) || (restoredEntry == key && SystemClock.elapsedRealtime() <= restoreUntil) ||
            (FmLyraReliability.songWindow(player.currentPosition, opening, allowTransitionPreparation) &&
                (opening || allowTransitionPreparation || entryAudibleAt?.let {
                    SystemClock.elapsedRealtime() - it <= FmLyraReliability.SongStartWindowMs
                } == true)) ||
            FmLyraReliability.arrivalWindow(arrivalKey == key, SystemClock.elapsedRealtime(), arrivalUntil) ||
            performanceHandoff.inWindow(key, transportEpoch, SystemClock.elapsedRealtime(),
                allowTransitionPreparation && lastBlocked == "Esperando transición")
        }
        val inSongWindow = inAnnouncementWindow()
        if (!inSongWindow && reservedSong?.mediaId == id && reservedSong?.fromKey != key) cancelStaging()
        val songPending = (opening && ordinaryOpening && announceSongs && title.isNotBlank()) || inSongWindow && FmLyraReliability.songEligible(lyraKind != null, announceSongs,
            key == skippedKey, title.isNotBlank(), gate.canStart(now, if (lyraKind != null) 0L else prefs.getInt("interval", 0).coerceIn(0,60) * 60_000L))
        // The title and greeting share the same musical deadline. A true cold
        // session has a separate owned pre-roll, not a late greeting extension.
        fun inGreetingWindow(): Boolean = inAnnouncementWindow()
        val greetingPending = key != skippedKey && inGreetingWindow() &&
            (if (opening && ordinaryOpening) announceGreeting && !intelligence.wasGreeted()
             else intelligence.greetingDue(announceGreeting, now))
        val crossmixProfile = voiceSession.profile
        if (!opening && !songPending && !greetingPending &&
            !clockDue && blocked == null && pauseAllowed(player) &&
            FmClockOnlyPolicy.allowsAutomaticReply(crossmixProfile)) {
            replies.next(now)?.let { startReply(it, player); return }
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
        if (clockDue) readyKinds += FmIntervention.HOUR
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
            readyKinds.retainAll(setOf(FmIntervention.HOUR))
            if (readyKinds.isEmpty()) {
                updateStatus("Solo introducciones · esperando ventana instrumental")
                if (!opening && normal) stageConfirmedSong(player, key, now, startNew = true)
                return
            }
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
        val priorityDue = songPending || greetingPending || clockDue
        val djClockUrgent = voiceSession.live && clockDue
        val clockHeldForMix = clockDue && isTransition && !clockMayUseMix
        if (clockHeldForMix) readyKinds.retainAll(setOf(FmIntervention.SONG, FmIntervention.GREETING))
        if (!priorityDue && readyKinds.isNotEmpty() && !allowTransitionPreparation &&
            !speechFitsWindow(6_000L, DjVoice.attack(app).toLong())) {
            updateStatus("FM · esperando ventana antes de la transición")
            return
        }
        if (!priorityDue && !allowTransitionPreparation && readyKinds.isNotEmpty()) {
            val quiet = if (mode == "adaptive") acousticWindow(4000L) else null
            readyKinds.removeAll { kind ->
                val age = when (kind) {
                    FmIntervention.CONTEXT -> contextSchedule.pendingAge(now)
                    FmIntervention.FACT -> facts.pendingAge(now)
                    else -> 0L
                }
                LyraSmartSpeech.shouldDeferForVocals(kind, mode, quiet, age)
            }
        }
        if (opening && (!normal || (!ordinaryOpening && (!songPending || lyraKind == null)))) return
        val plan = if (opening && ordinaryOpening) buildList {
                if (greetingPending) add(FmIntervention.GREETING)
                if (songPending) add(FmIntervention.SONG)
            }
            else if (opening) listOf(FmIntervention.SONG)
            else if ((djClockUrgent || clockDue && hours.pendingAge(now) >= FmLyraReliability.ClockPreferenceMs) && !clockHeldForMix)
                listOf(FmIntervention.HOUR)
            else scheduler.select(now, readyKinds, allowTransitionPreparation && !clockMayUseMix,
                preferOpening = FmIntervention.SONG in readyKinds || FmIntervention.GREETING in readyKinds,
                urgentClock = clockDue && !clockHeldForMix &&
                    FmIntervention.SONG !in readyKinds && FmIntervention.GREETING !in readyKinds)
        if (plan.isEmpty()) {
            if (!opening && normal) stageConfirmedSong(player, key, now, startNew = true)
            val waitingSong = key != skippedKey && title.isNotBlank() &&
                (lyraKind != null || announceSongs) && !gate.wasAnnounced()
            val waitingGreeting = key != skippedKey && announceGreeting && !intelligence.wasGreeted()
            val exhaustedSong = waitingSong && gate.exhausted()
            val exhaustedGreeting = waitingGreeting && intelligence.greetingExhausted()
            // Fixed, metadata-free status values for the UI and Bug Reporter.
            // Do not conceal an exhausted intervention behind "next event".
            updateStatus(when {
                clockHeldForMix -> "Hora pendiente · terminando transición"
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
        fun permitted() = voiceSession.permits(plan, voiceEnabled(), prefs.getBoolean("time", false), fxBusy = false)
        if (!permitted()) {
            updateStatus("Locución cancelada · configuración actualizada")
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
        // Only a welcome or title may own a pause. The hour always overlays.
        val pausePriority = songDue || greetingDue
        val clockOnly = hourDue && !songDue && !greetingDue
        val localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val stagedSong = reservedSong?.takeIf { draft ->
            !opening && songDue && lyraKind == null && !greetingDue &&
                draft.fromKey != key && draft.matches(id, title, artist) &&
                draft.remember == historyAllowed() && draft.phrasesEnabled == prefs.getBoolean("phrasesEnabled", true) &&
                draft.voice == DjVoice.stagePreferences(app) &&
                (draft.editorial == null || editorialRotation?.valid(draft.editorial.reservation,
                    currentEditorialRequest(draft.editorial, localHour, item), historyAllowed()) == true)
        }
        val selectedClock = if (clockOnly && dueClockSlot != null) {
            val preference = clockStylePreference()
            reservedClock?.takeIf { it.slot == dueClockSlot && clockReservationMatches(it, clockInterval, preference) }
                ?: makeClockDraft(dueClockSlot, clockInterval, preference)
        } else null
        val profile = stagedSong?.profile ?: selectedClock?.profile ?:
            delivery.select(plan, metadata?.let { contextLoader.snapshot(it).genre?.value }, localHour)
        val bank = personalities.bank(profile)
        val phrasesEnabled = prefs.getBoolean("phrasesEnabled", true)
        val rememberAtPlan = historyAllowed()
        val voiceAtPlan = DjVoice.stagePreferences(app).takeIf { provider == "fish" }
        fun currentVoiceMatches() = voiceAtPlan == null || voiceAtPlan == DjVoice.stagePreferences(app)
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
        val activeEditorial = mutableListOf<EditorialUse>()
        fun useEditorial(use: EditorialUse?): String? = use?.also { activeEditorial += it }?.reservation?.spokenText
        val greetingSelection = if (greetingDue && phrasesEnabled && (!opening || ordinaryOpening))
            reserveEditorial("greet:$key", requestEditorial("greeting", profile, localHour), rememberAtPlan) else null
        if (songDue && reservedSong?.mediaId == id && stagedSong == null) cancelStaging()
        val longSongMetadata = songDue && lyraKind == null && LyraFishDispatchPolicy.isLongMetadata(title, artist)
        val songSelection = if (songDue && phrasesEnabled && lyraKind == null && (!opening || ordinaryOpening) && !longSongMetadata) {
            stagedSong?.editorial ?: editorialSong("song:$key", profile, localHour, id.orEmpty(), title, artist, rememberAtPlan, item)
        } else null
        val songPhrase: String? = null
        val contextualPrefix: String? = null
        val temporal: TemporalChoice? = null
        val prefix: String? = null
        val interactiveMood = editorialMood(item)
        val interactiveSelection = if (songDue && lyraKind != null && phrasesEnabled) {
            interactiveRotation?.reserve(
                eventKey = "int:$key:${lyraKind.name}",
                event = LyraInteractiveBank.eventFor(lyraKind),
                profile = profile.id,
                mood = interactiveMood,
                slots = mapOf("artista" to artist, "canción" to title),
                remember = rememberAtPlan,
            )
        } else null
        val lyraTemplates = if (songDue && lyraKind != null && interactiveSelection == null) LyraVoiceComposer.templates(profile,lyraKind) else emptyList()
        val lyraKey = "lyra_" + profile.id + "_" + lyraKind?.name
        val lyraIndex = lyraTemplates.takeIf { it.isNotEmpty() }?.let { phraseIndex(lyraKey,it,rememberAtPlan) }
        val lyraTemplate = lyraIndex?.let { lyraTemplates[it] }
        val songText = if (opening && !ordinaryOpening) null else if (songDue) interactiveSelection?.spokenText
            ?: lyraTemplate?.let { LyraVoiceComposer.render(it,artist,title) }
            ?: useEditorial(songSelection) ?: stagedSong?.exactMessage
            ?: (if (longSongMetadata) LyraFishDispatchPolicy.minimalLongTitlePresentation(title, artist, id.orEmpty().hashCode())
                else songMessage(null,title,artist)) else null
        val cal = Calendar.getInstance()
        if (selectedClock != null) cal.timeInMillis = selectedClock.slot
        val shortClock = LyraTimeSync.shortClockFor(cal.timeInMillis)
        val chosenClockStyle = "minimal"
        val hourText = if (!hourDue) null else selectedClock?.message ?: shortClock
        val greeting = if (greetingDue)
            useEditorial(greetingSelection) ?: LyraVoiceComposer.greeting(localHour) else null

        // Facts are the existing verified rotating facts, not invented by a new template.
        // Only wrappers compatible with a verified datum may be selected.
        val rawFact = if (factDue) choose(FmIntervention.FACT) else null
        val fact = rawFact?.let {
            useEditorial(reserveEditorial("fact:$key", requestEditorial("fact", profile, localHour,
                fact = it, evidence = setOf("dato_verificado", "dato_musical_verificado")), rememberAtPlan)) ?: it
        }
        val bulletinText = external?.let {
            if (it.kind == BulletinKind.NEWS) it.text
            else useEditorial(reserveEditorial("weather:$key", requestEditorial("weather", profile, localHour,
                weather = it.text, evidence = it.evidence + "clima_verificado"), rememberAtPlan)) ?: it.text
        }
        val contextText = contextFact?.let {
            val evidence = mutableSetOf("dato_verificado")
            when (it.kind.name) {
                "ARTIST" -> evidence += "dato_artista_verificado"
                "GENRE" -> evidence += "dato_genero_verificado"
                "ALBUM" -> evidence += "dato_album_verificado"
            }
            useEditorial(reserveEditorial("context:$key", requestEditorial("context", profile, localHour,
                fact = it.text, evidence = evidence), rememberAtPlan)) ?: it.text
        }
        // One leading cue, matched to the actually spoken first editorial phrase.
        // NEWS/HOUR never inherit a playful cue from an unrelated personality.
        val selectedDirection = when {
            hourDue && !songDue && !greetingDue -> "neutral"
            external?.kind == BulletinKind.NEWS -> "calm clear"
            greeting != null && greetingSelection != null -> greetingSelection.reservation.phrase.emotion
            interactiveSelection != null -> interactiveSelection.phrase.emotion
            songSelection != null -> songSelection.reservation.phrase.emotion
            else -> activeEditorial.firstOrNull()?.reservation?.phrase?.emotion
        }
        val useFreshEditorial = activeEditorial.isNotEmpty() || interactiveSelection != null
        val message = listOfNotNull(greeting, songText, hourText, fact, contextText, bulletinText).joinToString(" ")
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
        activeClock = clockOnly
        activePriority = clockOnly || pausePriority
        preparingTransition = allowTransitionPreparation && !clockOnly
        scheduler.attempted(plan, now)
        updateStatus(if (external != null) "Preparando boletín · ${external.source}" else if (contextFact != null) "Preparando contexto musical · ${contextFact.source}" else if (hourDue && !songDue) "Preparando anuncio horario…" else "Generando locución…")
        val sessionId = if (opening) {
            pausedDeck = player
            openingFailed = false
            preparingOpening.value = true
            // Preserve the request until the audio actually begins, even after a preparation timeout.
            val selectionId = existingOpening ?: LyraSpeechRequests.selection(id)
            openingOrdinary = ordinaryOpening
            session.open(title, artist, selectionId).also { openingId = it }
        } else null
        active = scope.launch {
            val clips = mutableListOf<File>()
            var started = false
            var completed = false
            var preparedProgressive: ProgressiveFishStream? = null
            val activeDispatchTokensForCleanup = mutableSetOf<Long>()
            try {
                val split = !hourDue && !factDue && !greetingDue && songDue && songPhrase != null
                // Keep original prefix assets and reuse the title/artist separately, both from Fish.
                val titleDetail = title + if (artist.isBlank()) "." else ", de " + artist + "."
                val plainSong = songDue && !hourDue && !factDue && contextFact == null && external == null
                // Reconstruct older exact hashes for the same title, artist, greeting and current personality.
                val alternatives = if (!opening && plainSong && !useFreshEditorial && lyraKind != null) {
                    val sameSong = if (lyraTemplate != null) lyraTemplates.map { LyraVoiceComposer.render(it,artist,title) }
                        else if (phrasesEnabled) (bank.entries(FmIntervention.SONG) + personalities.temporal.entries(FmTimeBand.fromHour(localHour),profile))
                            .map { it.replace("Mochy DJ","Mochi DJ").trimEnd(':','.','…') + ": " + titleDetail }
                        else emptyList()
                    (sameSong + listOf("Suena $titleDetail","Aquí tienes $titleDetail")).map {
                        listOfNotNull(greeting,it).joinToString(" ")
                    }
                } else emptyList()
                val editorial = lyraKind != null && LyraEditorial.editorial(lyraKind)
                val sessionGreeting = if (!ordinaryOpening && sessionId != null &&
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
                    val interactiveOpening = interactiveSelection?.let { res ->
                        // Only SURPRISE uses an optional verified editorial fact (preserves LyraSessionTest).
                        val verifiedFact = info?.second?.takeIf { editorial && !(historyAllowed() && contextMemory.contains(it.key)) }
                        val combined = listOfNotNull(res.spokenText, verifiedFact?.text).joinToString(" ")
                        LyraOpening(combined, verifiedFact)
                    }
                    (interactiveOpening ?: LyraEditorial.opening(id.orEmpty(), if (phrasesEnabled) lyraKind else LyraSpeechKind.SONG,
                        title, artist, profile, snapshot, info?.second, fields, DjVoice.speed(app), variant, sessionGreeting) { factKey ->
                        historyAllowed() && contextMemory.contains(factKey)
                    }).also { result ->
                        session.advance(sessionId, LyraSessionStage.VOICE, result.text, result.fact?.source.orEmpty())
                    }
                } else null
                val speechText = script?.text ?: message
                if (sessionId != null && ordinaryOpening)
                    session.advance(sessionId, LyraSessionStage.VOICE, speechText)
                val safeSubject = if (!opening && plainSong && !greetingDue && temporal == null && contextualPrefix == null && lyraKind == null && historyAllowed())
                    LyraVoiceLibrary.songSubject(id,title,artist) else null
                val libraryGreeting = if (opening && !ordinaryOpening) sessionGreeting else greeting
                val fallbackAlternatives = if (opening && !ordinaryOpening && plainSong && !editorial) listOf("Aquí tienes $titleDetail","Suena $titleDetail","Abrimos esta sesión con $titleDetail")
                    .map { listOfNotNull(libraryGreeting,it).joinToString(" ") } else emptyList()
                val genericAlternatives = if (plainSong && phrasesEnabled && !opening && !useFreshEditorial && lyraKind != null)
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
                val separateGreeting = greeting?.takeIf { stagedSong != null && songText != null }
                var greetingIncluded = greetingDue && separateGreeting == null
                val fgEventKey = when {
                    clockOnly && dueClockSlot != null -> selectedClock?.dispatchKey ?: "clock:$dueClockSlot"
                    songDue -> stagedSong?.dispatchKey ?: currentSongDispatchKey ?: "song:$key"
                    greetingDue -> "greet:$key"
                    else -> "fm:$key:${plan.joinToString("+")}"
                }
                suspend fun prepareVoice(ignoreCache: Boolean = false): PreparedDjSpeech {
                    if (generation != currentGeneration || !permitted() || !currentVoiceMatches())
                        throw CancellationException("Locución invalidada")
                    val matchedClockStage = selectedClock?.takeIf { it === reservedClock }
                    val pendingJob = if (ignoreCache) null else when {
                        stagedSong != null && stagedSong.result == null -> stageJob
                        matchedClockStage != null && matchedClockStage.result == null -> clockStageJob
                        else -> null
                    }
                    val joinLimit = LyraFishDispatchPolicy.pendingStageJoinBudgetMs(
                        when {
                            opening -> null
                            songDue -> FmLyraReliability.PriorityPreparationMs
                            greetingDue && !hourPending -> FmLyraReliability.GreetingPreparationMs
                            greetingDue -> FmLyraReliability.PriorityPreparationMs
                            hourDue -> (LyraTimeSync.ClockDispatchDeadlineMs - hours.pendingAge(now)).coerceAtLeast(250L)
                            else -> null
                        }
                    )
                    if (pendingJob != null) {
                        // Let an already in-flight confirmed request finish within the preparation budget
                        // instead of killing it at 3 s and issuing a duplicate POST for the same event.
                        if (withTimeoutOrNull(joinLimit) { pendingJob.join(); true } != true) {
                            pendingJob.cancelAndJoin()
                            if (stagedSong?.networkDispatched == true && stagedSong.result == null)
                                stagedSong.result = DjVoice.StageResult.REQUEST_FAILED
                            if (matchedClockStage?.networkDispatched == true && matchedClockStage.result == null)
                                matchedClockStage.result = DjVoice.StageResult.REQUEST_FAILED
                            recordLyraEvent(if (clockOnly) "CLOCK_STAGE_LATE" else "SONG_STAGE_LATE")
                        }
                    }
                    val titleOrEvent = FmSessionSyncPolicy.takeConfirmedVoice(null) {
                        DjVoice.prepare(app, provider, if (separateGreeting != null) checkNotNull(songText) else speechText,
                            prefix.takeIf { split }, titleDetail.takeIf { split }, profile,
                            external?.kind == BulletinKind.NEWS, alternatives, opening = opening,
                            ignoreCache = ignoreCache, subject = safeSubject.takeUnless { useFreshEditorial }, genericAlternatives = genericAlternatives,
                            fallbackAlternatives = fallbackAlternatives, dynamic = hourDue || external != null,
                            libraryDetail = libraryDetail, greetingFragment = libraryGreeting,
                            cacheEligible = { text -> cacheUses(text).all { eligible(it.template) } },
                            cacheCompatible = { text -> equivalent(text) || knownAlternatives.resolve(text) != null },
                            cacheRank = { text -> cacheUses(text).maxOfOrNull { rank(it.template) } ?: 0 },
                            exactPresentation = songDue || greetingDue || opening || hourDue || useFreshEditorial || external != null,
                            editorialDirection = selectedDirection, freshEditorial = useFreshEditorial,
                            eventDispatchKey = fgEventKey)
                    }
                    preparedProgressive = titleOrEvent.progressiveStream
                    activeDispatchTokensForCleanup += titleOrEvent.dispatchTokens.values
                    clips += titleOrEvent.files
                    if (separateGreeting != null) {
                        // An already confirmed title keeps its exact text/request.
                        // A ready greeting may precede it in the same output lane.
                        greetingIncluded = false
                        if (titleOrEvent.progressiveStream == null && !ignoreCache && !hourPending) {
                            val welcome = withTimeoutOrNull(200L) {
                                try {
                                    DjVoice.prepare(app, provider, separateGreeting, personality = profile,
                                        exactPresentation = true, cacheOnly = true).also {
                                            clips += it.files
                                            activeDispatchTokensForCleanup += it.dispatchTokens.values
                                        }
                                } catch (_: DjVoice.SpeechOutputFailure) {
                                    null
                                }
                            }
                            if (welcome != null) {
                                greetingIncluded = true
                                return titleOrEvent.copy(files = welcome.files + titleOrEvent.files, spokenText = speechText,
                                    dispatchTokens = welcome.dispatchTokens + titleOrEvent.dispatchTokens)
                            }
                        }
                    }
                    return titleOrEvent
                }
                // The title's useful musical window stays short even if Fish is
                // slow. A standalone welcome retains its short session window.
                val preparationLimit: Long? = when {
                    opening -> null
                    songDue -> FmLyraReliability.PriorityPreparationMs
                    greetingDue && !hourPending -> FmLyraReliability.GreetingPreparationMs
                    greetingDue -> FmLyraReliability.PriorityPreparationMs
                    hourDue -> (LyraTimeSync.ClockDispatchDeadlineMs - hours.pendingAge(now)).coerceAtLeast(250L)
                    else -> null
                }
                var prepared = if (preparationLimit != null) withTimeout(preparationLimit) { prepareVoice() } else prepareVoice()
                ensureActive()
                if (generation != currentGeneration) return@launch
                activeVoiceAllowed = { permitted() && (started || currentVoiceMatches()) &&
                    DjVoice.preparedAllowed(app, prepared.source, provider) }
                if (sessionId != null) session.advance(sessionId, LyraSessionStage.READY,
                    prepared.spokenText ?: speechText, if (prepared.spokenText != null && prepared.spokenText != speechText) "" else script?.fact?.source.orEmpty())
                var voiceSource = prepared.source
                var duration: Long? = null
                var speechBudget = 20_000L
                var pauseOnAudible = false
                ensureActive()
                fun sameTrack() = generation == currentGeneration && transportEpoch == intentEpoch &&
                    (if (clockOnly) ownsClock() && clockPlaybackIntent
                     else currentKey == key && player.currentMediaItem?.mediaId == id) &&
                    SpeechRouteGuard.matches(speechDevice?.id, outputDevice()?.id)
                if (preparingTransition) {
                    val ready = withTimeoutOrNull(25_000L) {
                        while (sameTrack() && player.playWhenReady && lastBlocked == "Esperando transición") delay(100L)
                        sameTrack() && player.isPlaying && lastBlocked == null
                    } ?: false
                    preparingTransition = false
                    if (!ready) { recordLyraEvent("SONG_WINDOW_MISSED"); return@launch }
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
                    (if (clockOnly) clockPlaybackIntent else player.isPlaying || (pausedDeck === player && !player.playWhenReady && pauseAllowed(player)))
                // Explicit owned sessions wait for the bounded provider/decoder
                // deadlines, not the ordinary musical-intervention age limit.
                fun planValid() = opening || (clockOnly && sameTrack()) || speechPlan.valid(currentKey,generation,transportEpoch,SystemClock.elapsedRealtime())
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
                // Aligned clocks own an exact wall-clock slot. Only the optional
                // elapsed playback timer may refresh the announcement minute.
                var activeHourMinute = hourMinute
                var clockRefreshes = 0
                if (hourDue && selectedClock != null && !LyraTimeSync.isSlotValidForDjClock(activeHourMinute * 60_000L, System.currentTimeMillis())) {
                    updateStatus("Hora omitida por expiración del minuto")
                    hours.consumed()
                    return@launch
                }
                if (hourDue && selectedClock == null && !voiceSession.live && LyraTimeSync.shouldRegenerateClock(activeHourMinute, System.currentTimeMillis(), hours.pending(SystemClock.elapsedRealtime()), clockRefreshes)) {
                    val freshWall = System.currentTimeMillis()
                    val freshShort = LyraTimeSync.shortClockFor(freshWall)
                    val freshHourText = freshShort
                    val refreshedMessage = listOfNotNull(greeting, freshHourText, fact, songText, contextText, bulletinText).joinToString(" ")
                    prepared.dispatchTokens.values.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
                    runCatching { prepared.progressiveStream?.close() }
                    updateStatus("Actualizando anuncio horario…")
                    prepared = DjVoice.prepare(app, provider, refreshedMessage, personality = profile, opening = opening, dynamic = true,
                        exactPresentation = true, editorialDirection = selectedDirection, freshEditorial = useFreshEditorial,
                        eventDispatchKey = fgEventKey)
                    preparedProgressive = prepared.progressiveStream
                    activeDispatchTokensForCleanup += prepared.dispatchTokens.values
                    clips += prepared.files
                    voiceSource = prepared.source
                    activeVoiceAllowed = { permitted() && (started || currentVoiceMatches()) &&
                    DjVoice.preparedAllowed(app, prepared.source, provider) }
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
                fun validatePendingSpeech() {
                    if (!started && activeEditorial.any { use ->
                            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                            editorialRotation?.valid(use.reservation, currentEditorialRequest(use, hour, item),
                                rememberAtPlan && historyAllowed()) != true
                        }) {
                        recordLyraEvent("EDITORIAL_RESERVATION_CHANGED")
                        throw CancellationException("Editorial reservation expired")
                    }
                    if (songDue && !started && !inAnnouncementWindow()) {
                        recordLyraEvent("SONG_WINDOW_MISSED")
                        updateStatus("FM · anuncio fuera de la ventana de inicio")
                        throw CancellationException("Song announcement expired")
                    }
                    if (greetingDue && !songDue && !started && !inGreetingWindow())
                        throw CancellationException("Greeting window expired")
                    if (hourDue && !started) {
                        val minuteCurrent = LyraTimeSync.isMinuteCurrent(activeHourMinute, System.currentTimeMillis())
                        val matchedSlot = selectedClock == null || hours.pendingClockSlot() == selectedClock.slot &&
                            System.currentTimeMillis() - selectedClock.slot <= LyraTimeSync.ClockDispatchDeadlineMs &&
                            clockReservationMatches(selectedClock, DjVoice.hourInterval(app), clockStylePreference())
                        if (!hours.pending(SystemClock.elapsedRealtime()) || !minuteCurrent || !matchedSlot ||
                            !prefs.getBoolean("time", false)) {
                            if (!minuteCurrent && hours.pendingClockSlot() == selectedClock?.slot) hours.consumed()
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
                    confirmSignalPosition = true, dispatchTokens = prepared.dispatchTokens,
                    progressiveStream = prepared.progressiveStream, onReady = { measured ->
                        duration = measured
                        speechBudget = measured ?: 20_000L
                    }, beforeStart = {
                        if (!valid() || (!started && !planValid()))
                            throw CancellationException("Track changed or speech plan expired")
                        // Revalidate before the first fade, not just after it, to avoid audible dips for stale announcements.
                        validatePendingSpeech()
                        val fits = fitsIntro()
                        if (!started && !clockOnly && introEnabled && mode == "intro" && !fits) throw CancellationException("Intro too short")
                        val estimatedLength = duration
                            ?: LyraFishDispatchPolicy.estimateFinalDurationMs(prepared.spokenText ?: speechText)
                                .takeIf { it > 0L }
                            ?: FmLyraReliability.estimatedSpeechMs(songDue, greetingDue, hourDue)
                        val pause = opening || !clockOnly && introEnabled &&
                            FmAdaptivePolicy.shouldPause(mode, pausePriority, fits, pauseAllowed(player), estimatedLength)
                        if (!started) activeIntroEnd = if (!pause && !clockOnly && introEnabled && fits && mode != "overlay" && (pausePriority || mode == "intro")) intro.end else null
                        val canUseOwnedPause = opening || pausedDeck === player || !started && pause
                        if (!pausePriority && !clockOnly && !canUseOwnedPause && !speechFitsWindow(speechBudget, DjVoice.attack(app).toLong())) {
                            updateStatus("FM · locución aplazada por transición")
                            throw CancellationException("Insufficient speech window")
                        }
                        if (!started && activeIntroEnd != null && !fitsIntro()) {
                            if (mode == "intro") throw CancellationException("Intro too short")
                            // Adaptive mode uses an owned pause or normal ducking when the intro no longer fits.
                            activeIntroEnd = null
                        }
                        pauseOnAudible = !started && !opening && !clockOnly && pause
                        if (!valid()) throw CancellationException("Track changed")
                        if (!pausePriority && !clockOnly && pausedDeck !== player && !speechFitsWindow(speechBudget, 0L)) {
                            updateStatus("FM · locución aplazada por transición")
                            throw CancellationException("Insufficient speech window")
                        }
                        activeIntroEnd?.let {
                            if (SmartIntroWindow.stop(it, player.currentPosition)) {
                                if (mode == "intro") throw CancellationException("Intro ended")
                                activeIntroEnd = null
                            }
                        }
                        // 3.5.10 A2: Decoder is READY and all window/validity checks passed.
                        // Run bounded pre-attenuation BEFORE player.play() so first syllables are not masked,
                        // without marking editorial audible or committing pause ownership yet.
                        validatePendingSpeech()
                        if (pausedDeck !== player) {
                            val overlayGain = DjVoice.musicGain(DjVoice.musicPercent(app))
                            val target = if (pauseOnAudible && pauseAllowed(player)) 0f else overlayGain
                            ramp(target, FmLyraReliability.preAttenuationMs(DjVoice.attack(app))) { valid() }
                            if (!valid()) {
                                volume(1f)
                                throw CancellationException("Track changed during voice pre-attenuation")
                            }
                        }
                    }, onStart = { _ ->
                        if (!valid() || !planValid()) throw CancellationException("Locución invalidada")
                        validatePendingSpeech()
                        if (!started) {
                            started = true
                            interactiveSelection?.let { interactiveRotation?.markAudible(it) }
                            (if (greetingIncluded && greetingDue) greetingSelection
                             else if (songDue) songSelection else activeEditorial.firstOrNull())?.let(::markEditorial)
                            if (greetingIncluded || sessionGreeting != null) intelligence.consumeGreeting()
                            if (songDue && (!greetingIncluded || !greetingDue) && sessionGreeting == null && !opening)
                                gate.completed(SystemClock.elapsedRealtime())
                            recordLyraEvent(if (songDue) "SONG_AUDIBLE" else if (hourDue) "CLOCK_AUDIBLE" else if (greetingDue) "GREETING_AUDIBLE" else "OTHER_AUDIBLE")
                            // A partially heard clock must not repeat after a natural handoff.
                            if (clockOnly && hourDue) {
                                selectedClock?.let { prefs.edit().putLong("fmClockOnsetAfterSlotMs",
                                    (System.currentTimeMillis() - it.slot).coerceAtLeast(0L)).apply() }
                                hours.consumed()
                            }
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
                                    .putLong("fmAnnouncementPositionMs", player.currentPosition.coerceAtLeast(0L))
                                    .apply {
                                        entryAudibleAt?.let { putLong("fmAnnouncementAfterPromotionMs", (audibleAt - it).coerceAtLeast(0L)) }
                                    }.apply()
                            }
                            updateStatus(if (hourDue && !songDue) "Anunciando hora" else "Reproduciendo locución")
                            // Music was already pre-attenuated in beforeStart; commit owned pause
                            // or ensure overlay gain now that real PCM progress is confirmed.
                            if (pausedDeck !== player) {
                                val takePause = pauseOnAudible && pauseAllowed(player)
                                val overlayGain = DjVoice.musicGain(DjVoice.musicPercent(app))
                                if (takePause) {
                                    if (pauseAllowed(player)) {
                                        pausedDeck = player
                                        activeIntroEnd = null
                                        player.pause()
                                    } else volume(overlayGain)
                                } else {
                                    volume(overlayGain)
                                }
                            }
                        }
                    })
                }
                try {
                    playPrepared()
                } catch (e: CancellationException) {
                    if (FmLyraReliability.shouldRestoreGainOnAbort(started, preDucked = true, ownsPause = pausedDeck === player)) {
                        volume(1f)
                    }
                    throw e
                } catch (e: Exception) {
                    if (FmLyraReliability.shouldRestoreGainOnAbort(started, preDucked = true, ownsPause = pausedDeck === player)) {
                        volume(1f)
                    }
                    if (prepared.progressiveStream != null || !FmLyraReliability.canRetryUnheard(started, sameTrack(), valid(), voiceSource.startsWith("Fish", ignoreCase = true))) throw e
                    if (pausedDeck !== player) volume(1f)
                    if (e is DjVoice.SpeechOutputFailure && e.corruptClip) {
                        prepared.dispatchTokens.values.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
                        DjVoice.invalidateSilentCache(app, prepared)
                        prepared = prepareVoice(ignoreCache = true)
                        if (sessionId != null) session.updateReadySpeech(sessionId, prepared.spokenText ?: speechText,
                            if (prepared.spokenText != null && prepared.spokenText != speechText) "" else script?.fact?.source.orEmpty())
                        voiceSource = prepared.source
                    }
                    if (!valid()) throw CancellationException("Track changed before voice retry")
                    playPrepared()
                }
                ensureActive()
                if (generation != currentGeneration || !sameTrack()) return@launch
                completed = true
                activeEditorial.forEach(::markEditorial)
                if (songDue) {
                    if (lyraKind != null && sessionId == null) LyraSpeechRequests.consume(id)
                    gate.completed(SystemClock.elapsedRealtime())
                    if (reservedSong?.mediaId == id) cancelStaging()
                    temporalCadence.consumed(songSelection?.request?.category == "temporal" ||
                        cacheUses(prepared.spokenText ?: speechText).any { it.temporal })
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
                if (greetingIncluded || sessionGreeting != null) intelligence.consumeGreeting()
                if (external != null) bulletins.consume(external)
                if (sessionId != null && started && editorial && (prepared.spokenText == null || prepared.spokenText == speechText)) {
                    prefs.edit().putInt("lyraOpeningVariant", 1 - (prefs.getInt("lyraOpeningVariant", 0) and 1)).apply()
                    script?.fact?.let {
                        contextEngine.consume(it)
                        contextLoader.consumeArtistFact(it)
                    }
                }
                // Mark the clock announcement consumed only when the whole clip finished.
                if (hourDue) { if (!clockOnly) hours.consumed(); lastLyraClockStyle = chosenClockStyle }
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
                    recordLyraEvent(if (songDue) "SONG_PREP_TIMEOUT" else if (hourDue) "CLOCK_PREP_TIMEOUT" else "GREETING_PREP_TIMEOUT")
                    if (hourDue) hours.failed(SystemClock.elapsedRealtime())
                    if (factDue) facts.failed(SystemClock.elapsedRealtime())
                    if (greetingDue) intelligence.failGreeting(SystemClock.elapsedRealtime())
                    if (contextFact != null) contextSchedule.failed(SystemClock.elapsedRealtime())
                    if (external != null) bulletins.failed(external, SystemClock.elapsedRealtime())
                    if (sessionId == null) {
                        val reason = when {
                            songDue -> "Canción omitida · la voz no llegó a tiempo"
                            hourDue -> "Hora omitida · la voz no llegó a tiempo"
                            else -> "Tiempo de espera de locución agotado"
                        }
                        prefs.edit().putString("fmVoiceDiagnostic", reason).apply()
                        updateStatus(reason)
                    }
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
                    recordLyraEvent(if (songDue) "SONG_FAILED" else if (hourDue) "CLOCK_FAILED" else if (greetingDue) "GREETING_FAILED" else "OTHER_FAILED")
                    if (sessionId != null) holdOpeningFailure(sessionId, "Salida de voz: " + reason)
                    else {
                        prefs.edit().putString("fmVoiceDiagnostic", "Salida de voz: " + reason).apply()
                        updateStatus("Error de locución: " + reason)
                    }
                }
            } finally {
                activeDispatchTokensForCleanup.forEach(LyraFishDispatchPolicy.ledger::recordAborted)
                activeEditorial.forEach { editorialRotation?.cancel(it.reservation) }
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
                        activeClock = false
                        activePriority = false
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
    private fun clockMessage(cal: Calendar): String = LyraFishDispatchPolicy.clockHourAndMinutes(cal)
    private fun cancel() {
        activeClock = false
        activePriority = false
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
    fun close() {
        cancelForTransport(discardReplies = true)
        cancelStaging(includeClock = true)
        scheduler.reset()
        intro.clear()
        bulletins.close()
        contextLoader.clear()
        contextEngine.reset()
        cancel()
        scope.cancel()
    }
}

