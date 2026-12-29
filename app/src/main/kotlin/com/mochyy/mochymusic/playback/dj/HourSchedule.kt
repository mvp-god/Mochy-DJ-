package com.mochyy.mochymusic.playback.dj

import java.util.Calendar

/** One due event at most. No catch-up announcements while paused or after a long interruption. */
internal class HourSchedule(private val pendingWindowMs: Long = 60_000L) {
    private var config: Pair<Int, Boolean>? = null
    private var previousNow: Long? = null
    private var previousPlaying = false
    private var previousIntent = false
    private var previousTransientGap = false
    private var slot: Long? = null
    private var zone: String? = null
    private var lastWall: Long? = null
    private var dueSlot: Long? = null
    private var elapsed = 0L
    private var dueAt: Long? = null
    private var retryAt = 0L
    private var failures = 0
    /** 3.5.9: a slot boundary crossed while listening intent was briefly absent; recovered inside [LateSlotGraceMs]. */
    private var missedSlot: Long? = null

    fun tick(now: Long, wall: Long, playing: Boolean, enabled: Boolean, minutes: Int, clock: Boolean, keepPending: Boolean = playing, recoverTransientGap: Boolean = false): Boolean {
        // Only a positively identified handoff can recover a slot after lost intent.
        // A real user pause is the default and cancels pending/missed slots.
        if (!enabled) { reset(); return false }
        val interval = minutes.takeIf { it in intervals } ?: 30
        val newConfig = interval to clock
        val nextSlot = if (clock) clockSlot(wall, interval) else null
        val timezone = if (clock) java.util.TimeZone.getDefault().id else null
        val clockChanged = clock && lastWall?.let { previousWall ->
            val elapsedDelta = previousNow?.let { now - it } ?: 0L
            kotlin.math.abs(wall - previousWall - elapsedDelta) > 5_000L
        } == true
        if (config != newConfig || timezone != zone || clockChanged) {
            reset()
            config = newConfig
            slot = nextSlot
            zone = timezone
            lastWall = wall
            previousNow = now
            previousPlaying = playing
            previousIntent = keepPending
            previousTransientGap = !keepPending && recoverTransientGap
            return false
        }
        val delta = previousNow?.let { (now - it).coerceIn(0L, 2000L) } ?: 0L
        previousNow = now
        lastWall = wall
        if (clock) {
            if (!keepPending && !recoverTransientGap) { clearDue(); missedSlot = null }
            if (!previousIntent && dueSlot?.let { wall - it !in 0 until LateSlotGraceMs } == true) clearDue()
            if (nextSlot != slot) {
                // A backwards clock correction is not a new announcement.
                if (keepPending && previousIntent && slot != null && nextSlot != null && nextSlot > slot!! &&
                    wall - nextSlot < 60_000L) {
                    clearDue()
                    markDue(now - (wall - nextSlot), nextSlot)
                } else if ((recoverTransientGap || (keepPending && previousTransientGap)) &&
                    slot != null && nextSlot != null && nextSlot > slot!!) {
                    missedSlot = nextSlot
                }
                slot = nextSlot
            }
            // A brief loss of listening intent (buffering, focus blip, route change) exactly at the boundary
            // must not swallow the hour; recover it only while the slot is still fresh and the time is still right.
            missedSlot?.let { missed ->
                val late = wall - missed
                if (late !in 0 until LateSlotGraceMs || missed != nextSlot) missedSlot = null
                else if (keepPending) {
                    missedSlot = null
                    clearDue()
                    markDue(now - late, missed)
                }
            }
        } else if (playing && previousPlaying) {
            elapsed += delta
            val intervalMs = interval * 60_000L
            if (elapsed >= intervalMs) {
                elapsed %= intervalMs
                markDue(now)
            }
        }
        previousPlaying = playing
        previousIntent = keepPending
        previousTransientGap = !keepPending && recoverTransientGap
        // Brief route/focus/queue handoffs may temporarily withdraw listening intent
        // AFTER a clock slot became due. Preserve its original age and retry budget.
        if (dueAt?.let { now - it >= pendingWindowMs } == true ||
            !keepPending && (!recoverTransientGap || !clock || dueSlot?.let { wall - it in 0 until LateSlotGraceMs } != true)) clearDue()
        return pending(now)
    }

    fun pendingClockSlot(): Long? = dueSlot.takeIf { previousIntent }
    fun pending(now: Long): Boolean = previousIntent && dueAt?.let { now - it in 0 until pendingWindowMs && now >= retryAt && failures < 3 } == true
    fun pendingAge(now: Long): Long = dueAt?.let { (now - it).coerceAtLeast(0L) } ?: 0L
    fun consumed() = clearDue()
    fun cancelForUserPause() { clearDue(); missedSlot = null; previousIntent = false; previousTransientGap = false }
    fun failed(now: Long, providerRetryAt: Long? = null) { failures++; retryAt = maxOf(now + 5000L, providerRetryAt ?: 0L); if (failures >= 3) clearDue() }
    fun deferUntil(until: Long) { if (dueAt != null) retryAt = maxOf(retryAt, until) }
    private fun markDue(now: Long, wallSlot: Long? = null) {
        // Keep a single pending event, including its original age, rather than queueing old announcements.
        if (dueAt?.let { now - it in 0 until pendingWindowMs } == true) return
        dueAt = now; dueSlot = wallSlot; retryAt = now; failures = 0
    }
    private fun clearDue() { dueAt = null; dueSlot = null; retryAt = 0L; failures = 0 }
    fun reset() { missedSlot = null; config = null; previousNow = null; previousPlaying = false; previousIntent = false; previousTransientGap = false; slot = null; zone = null; lastWall = null; elapsed = 0; clearDue() }

    companion object {
        val intervals = listOf(5, 10, 15, 20, 30, 60)
        const val LateSlotGraceMs = 20_000L
        fun clockSlot(wall: Long, interval: Int): Long {
            val cal = Calendar.getInstance().apply { timeInMillis = wall }
            return wall - cal.get(Calendar.MILLISECOND) - cal.get(Calendar.SECOND) * 1000L -
                (cal.get(Calendar.MINUTE) % interval) * 60_000L
        }
    }
}
