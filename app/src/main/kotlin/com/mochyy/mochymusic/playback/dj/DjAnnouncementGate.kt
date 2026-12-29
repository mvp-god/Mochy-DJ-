package com.mochyy.mochymusic.playback.dj

/** A canceled synthesis is not a played announcement. All calls on service main thread. */
internal class DjAnnouncementGate {
    private var key: String? = null
    private var announced = false
    private var attempts = 0
    private var resumeRetryUsed = false
    private var retryAt = 0L
    private var lastAt: Long? = null

    fun observe(track: String?): Boolean {
        if (track == key) return false
        key = track
        announced = false
        attempts = 0
        resumeRetryUsed = false
        retryAt = 0L
        return true
    }
    fun reset() { observe(null); lastAt = null }
    fun canStart(now: Long, intervalMs: Long): Boolean =
        key != null && !announced && attempts < 3 && now >= retryAt &&
            intervalElapsed(now, intervalMs)
    fun intervalElapsed(now: Long, intervalMs: Long): Boolean =
        lastAt?.let { now - it >= intervalMs } ?: true
    fun completed(now: Long) { announced = true; lastAt = now }
    // Legacy callers/tests retain the former completion API.
    fun started(now: Long) = completed(now)
    fun failed(now: Long, providerRetryAt: Long? = null) {
        if (!announced) { attempts++; retryAt = maxOf(now + 3000L * attempts, providerRetryAt ?: 0L) }
    }
    fun deferUntil(until: Long) { if (!announced) retryAt = maxOf(retryAt, until) }
    fun interrupted(now: Long) { if (!announced) retryAt = maxOf(retryAt, now + 500L) }

    // A deliberate listening break may recover one previously exhausted but
    // unheard announcement. Do not consume or retry an audible announcement,
    // replenish the budget repeatedly, or shorten the original failure backoff.
    fun rearmUnheardOnResume(): Boolean {
        if (key == null || announced || attempts < 3 || resumeRetryUsed) return false
        attempts = 2
        resumeRetryUsed = true
        return true
    }
    /** Leaving DJ QORE: an unheard announcement gets a fresh budget; an audible one is never repeated. */
    fun restoreAfterDj() {
        if (key == null || announced) return
        attempts = 0
        retryAt = 0L
        resumeRetryUsed = false
    }
    fun wasAnnounced() = announced
    fun exhausted() = attempts >= 3
}
