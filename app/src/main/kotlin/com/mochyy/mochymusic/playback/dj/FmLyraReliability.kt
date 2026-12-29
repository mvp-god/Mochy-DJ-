package com.mochyy.mochymusic.playback.dj

/** Acoustic evidence is advisory, never an unbounded veto against a due announcement. */
internal object FmLyraReliability {
    const val ArrivalWindowMs = 20_000L
    const val PriorityPreparationMs = 14_500L
    const val SongStartWindowMs = 12_000L
    const val GreetingPreparationMs = 20_000L
    const val GreetingExtensionMs = 0L
    const val MaximumAudibleTitleDelayMs = 5_000L
    // Clock starts when the real incoming deck is released after overlap, not
    // when it was promoted at a non-zero source timestamp.
    const val ReleaseWindowMs = 8_000L
    fun safeHandoffWindow(nowMs: Long, releasedAtMs: Long): Boolean =
        releasedAtMs >= 0L && nowMs - releasedAtMs in 0L..ReleaseWindowMs
    fun arrivalWindow(sameEntry: Boolean, now: Long, until: Long): Boolean =
        sameEntry && until > 0L && now in (until - ArrivalWindowMs)..until

    fun clockMayPreemptUnheard(priority: Boolean, ageMs: Long): Boolean =
        !priority || ageMs >= 30_000L

    const val ClockPreferenceMs = 8_000L
    const val SignalDeadlineMs = 4_000L
    const val ClockStartupReserveMs = 1000L

    // The voice is already audible when the clock duck begins; keep the attack
    // brief to avoid obscuring the first spoken words while music is still at full gain.
    fun clockAttackMs(configured: Int): Int = configured.coerceIn(100, 200)

    /** 3.5.10 A2: Bounded pre-attenuation executed after decoder READY and before player.play()
     * so Lyra's first syllables are never masked by full-volume music. */
    fun preAttenuationMs(configured: Int): Int = (configured / 2).coerceIn(120, 220)

    /** Restore music gain immediately if playback fails, cancels, or loses focus before audio onset. */
    fun shouldRestoreGainOnAbort(started: Boolean, preDucked: Boolean, ownsPause: Boolean): Boolean =
        !started && preDucked && !ownsPause

    // Decoding may fill the sink before playback reaches a silent prefix's end.
    fun signalReached(firstSignalPositionMs: Long?, currentPositionMs: Long): Boolean =
        firstSignalPositionMs != null && firstSignalPositionMs >= 0L && currentPositionMs >= firstSignalPositionMs
    fun estimatedSpeechMs(song: Boolean, greeting: Boolean, hour: Boolean): Long =
        if (song || greeting) 4_000L else if (hour) 2_200L else 6_000L

    fun deferClockForVocals(mode: String, acousticQuiet: Boolean?, dueAgeMs: Long): Boolean =
        mode == "adaptive" && acousticQuiet == false && dueAgeMs in 0 until ClockPreferenceMs

    // Strict introduction mode retains the listener's lyric-based boundary.
    // Adaptive mode can use complete measured silence at the head, or prefer an owned pause.
    fun introFits(mode: String, timedFit: Boolean, acousticQuiet: Boolean?, position: Long): Boolean =
        if (mode != "adaptive") timedFit else acousticQuiet != false &&
            (timedFit || (acousticQuiet == true && position in 0..SmartIntroWindow.MaxStartMs))

    fun songEligible(requested: Boolean, announceSongs: Boolean, skipped: Boolean, hasTitle: Boolean,
                     gateEligible: Boolean): Boolean =
        !skipped && hasTitle && gateEligible && (requested || announceSongs)

    // Bound the useful start of a song presentation independently of Fish retry time.
    // Incoming CrossMix may need a little longer to release the outgoing deck.
    // An expressly reserved opening already owns playback at position zero.
    fun songWindow(positionMs: Long, opening: Boolean, transitionPreparing: Boolean): Boolean =
        opening || positionMs in 0L..(if (transitionPreparing) 18_000L else SongStartWindowMs)

    // A request is acknowledged only after the full spoken presentation, or deliberate skip.
    fun requestConsumed(completed: Boolean, userSkipped: Boolean): Boolean = completed || userSkipped

    fun canRetryUnheard(started: Boolean, sameTrack: Boolean, safe: Boolean, fishVoice: Boolean): Boolean =
        !started && sameTrack && safe && fishVoice

    fun audibleSignal(frame: ShortArray): Boolean = frame.any { kotlin.math.abs(it.toInt()) >= 24 }
    fun voiceStarted(advancing: Boolean, pcmSignal: Boolean, gain: Float): Boolean =
        advancing && pcmSignal && gain.isFinite() && gain > 0f

    // Avoid exhausting the free endpoint or extending a producer-side transient opening deadline
    // to every subsequent song; explicit server/auth/rate-limit backoff is never shortened.
    fun retryMs(status: Int, retryAfter: String?, nowWall: Long, opening: Boolean, transientTimeout: Boolean): Long =
        if (status == 0 && opening && transientTimeout && retryAfter.isNullOrBlank()) 10_000L
        else FishCachePolicy.retryMs(status, retryAfter, nowWall)
}
