package com.mochyy.mochymusic.playback.dj

/** One pending event per service. Only a started intervention consumes its due event.
 * Pure arbitration, independent from Android audio and remote services.
 */
internal class FmSmartScheduler {
    private val since = mutableMapOf<FmIntervention, Long>()
    private val retry = mutableMapOf<FmIntervention, Long>()
    private var nextSpeechAt = 0L
    private var idleAt: Long? = null

    fun newSession(now: Long, playing: Boolean): Boolean {
        if (!playing) {
            if (idleAt == null) idleAt = now
            return false
        }
        val reset = idleAt?.let { now - it >= 15 * 60_000L } == true
        idleAt = null
        if (reset) reset()
        return reset
    }

    fun select(now: Long, ready: Set<FmIntervention>, transition: Boolean): List<FmIntervention> {
        since.keys.retainAll(ready)
        ready.forEach { since.putIfAbsent(it, now) }
        if (now < nextSpeechAt) return emptyList()
        val eligible = ready.filter { now >= (retry[it] ?: 0L) }.toSet()
        val song = FmIntervention.SONG in eligible
        val greeting = FmIntervention.GREETING in eligible
        // Greeting is one per session and may share the first song request.
        if (greeting && (!transition || song))
            return if (song) listOf(FmIntervention.GREETING, FmIntervention.SONG) else listOf(FmIntervention.GREETING)
        if (transition) return if (song) listOf(FmIntervention.SONG) else emptyList()
        val periodic = eligible.filter { it != FmIntervention.SONG && it != FmIntervention.GREETING }
        val oldest = periodic.minWithOrNull(compareBy<FmIntervention> { since[it] ?: now }
            .thenBy { if (it == FmIntervention.HOUR) 0 else 1 }.thenBy { it.ordinal })
        if (oldest != null && (!song || now - (since[oldest] ?: now) >= 20_000L)) return listOf(oldest)
        if (song) return listOf(FmIntervention.SONG)
        return oldest?.let { listOf(it) }.orEmpty()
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
        if (!preserveIdle) idleAt = null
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
