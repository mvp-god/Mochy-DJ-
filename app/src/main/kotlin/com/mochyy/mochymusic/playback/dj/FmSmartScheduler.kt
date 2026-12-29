package com.mochyy.mochymusic.playback.dj

/** One pending event per service. Only a completed intervention consumes its due event.
 * Pure arbitration, independent from Android audio and remote services.
 */
internal class FmSmartScheduler {
    private val since = mutableMapOf<FmIntervention, Long>()
    private val retry = mutableMapOf<FmIntervention, Long>()
    private var nextSpeechAt = 0L
    private var idleAt: Long? = null
    private var idleTaskRemoved = false
    private var lastListeningDay: Int? = null

    enum class PlaybackChange { NONE, RESUMED, NEW_SESSION }

    /**
     * An actual idle task dismissal is a listening-session boundary, even when
     * Android happens to retain this service. Dismissing the UI while music
     * continues is not a new session.
     */
    fun taskRemovedWhileIdle(now: Long) {
        if (idleAt == null) idleAt = now
        idleTaskRemoved = true
    }

    /** Read-only preview; reservation must not consume the session boundary. */
    fun willStartNewSession(now: Long, localDay: Int?): Boolean {
        val idleFor = idleAt?.let { (now - it).coerceAtLeast(0L) }
        val changedDay = idleFor != null && idleFor >= ResumeIdleMs && localDay != null &&
            lastListeningDay != null && localDay != lastListeningDay
        return idleTaskRemoved || changedDay || (idleFor != null && idleFor >= SessionIdleMs)
    }

    fun observePlayback(now: Long, playing: Boolean, localDay: Int? = null): PlaybackChange {
        if (!playing) {
            if (idleAt == null) idleAt = now
            return PlaybackChange.NONE
        }
        val idleFor = idleAt?.let { (now - it).coerceAtLeast(0L) }
        val fresh = willStartNewSession(now, localDay)
        if (localDay != null) lastListeningDay = localDay
        idleTaskRemoved = false
        idleAt = null
        if (fresh) {
            reset()
            return PlaybackChange.NEW_SESSION
        }
        // A short transport or focus fluctuation is not a deliberate listening
        // break. Never repeatedly replenish exhausted speech at each tick.
        return if (idleFor != null && idleFor >= ResumeIdleMs) PlaybackChange.RESUMED
        else PlaybackChange.NONE
    }

    fun newSession(now: Long, playing: Boolean): Boolean =
        observePlayback(now, playing) == PlaybackChange.NEW_SESSION

    companion object {
        private const val SessionIdleMs = 15 * 60_000L
        private const val ResumeIdleMs = 1_500L

        // The Media3 play intent alone is insufficient: it may still be true
        // after ENDED/IDLE. Buffering and an FM-owned pause remain one session.
        fun listening(hasEntry: Boolean, playIntent: Boolean, playableState: Boolean,
                      audible: Boolean, ownedPause: Boolean, opening: Boolean): Boolean =
            hasEntry && (opening || ownedPause || audible || (playIntent && playableState))
    }

    fun select(now: Long, ready: Set<FmIntervention>, transition: Boolean, preferOpening: Boolean = false, urgentClock: Boolean = false): List<FmIntervention> {
        since.keys.retainAll(ready)
        ready.forEach { since.putIfAbsent(it, now) }
        val eligible = ready.filter { now >= (retry[it] ?: 0L) }.toSet()
        val song = FmIntervention.SONG in eligible
        val greeting = FmIntervention.GREETING in eligible
        // A fresh entry has a short useful opening. Existing ownership checks ensure
        // this bypasses only the inter-intervention cooldown, never concurrent speech.
        if (urgentClock && !transition && !greeting && FmIntervention.HOUR in eligible) return listOf(FmIntervention.HOUR)
        if (preferOpening && song) return if (greeting) listOf(FmIntervention.GREETING, FmIntervention.SONG) else listOf(FmIntervention.SONG)
        if (preferOpening && greeting && !transition) return listOf(FmIntervention.GREETING)
        if (now < nextSpeechAt) return emptyList()
        // Greeting is one per session and may share the first song request.
        if (greeting && (!transition || song))
            return if (song) listOf(FmIntervention.GREETING, FmIntervention.SONG) else listOf(FmIntervention.GREETING)
        if (transition) return if (song) listOf(FmIntervention.SONG) else emptyList()
        val periodic = eligible.filter { it != FmIntervention.SONG && it != FmIntervention.GREETING }
        val oldest = LyraSmartSpeech.selectPeriodic(periodic, since, now)
        if (oldest != null && (!song || now - (since[oldest] ?: now) >= 20_000L)) return listOf(oldest)
        if (song) return listOf(FmIntervention.SONG)
        return oldest?.let { listOf(it) }.orEmpty()
    }

    // A canceled/failed outgoing entry must not throttle a different incoming entry.
    fun trackChanged() {
        since.remove(FmIntervention.SONG)
        retry.remove(FmIntervention.SONG)
    }

    fun attempted(kinds: List<FmIntervention>, now: Long) {
        kinds.forEach { retry[it] = now + 4_000L }
    }
    fun finished(kinds: List<FmIntervention>, now: Long) {
        kinds.forEach { since.remove(it); retry.remove(it) }
        nextSpeechAt = now + 8_000L
    }
    fun reset(preserveIdle: Boolean = false) {
        since.clear(); retry.clear(); nextSpeechAt = 0L
        if (!preserveIdle) {
            idleAt = null
            idleTaskRemoved = false
        }
    }
}

/** Refresh time is committed after success, not on beginning a request. Failed/canceled
 * fetches have a bounded retry delay; playback transitions never invalidate a fetch.
 */
internal class FmRefreshSchedule {
    private var nextAt = 0L
    fun due(now: Long) = now >= nextAt
    fun started(now: Long) { nextAt = now + 60_000L }
    fun completed(now: Long, success: Boolean) { nextAt = now + if (success) 1_800_000L else 60_000L }
    fun reset() { nextAt = 0L }
}
