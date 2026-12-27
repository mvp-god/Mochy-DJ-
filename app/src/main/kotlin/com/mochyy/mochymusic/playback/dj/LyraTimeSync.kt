package com.mochyy.mochymusic.playback.dj

import java.util.Calendar

/**
 * Pure temporal synchronization policy for Lyra hour announcements.
 * Ensures scheduled time announcements are prepared shortly before the target
 * minute, validated immediately before audible onset, and regenerated with the
 * real clock minute if delayed across a minute boundary (e.g. 15:05 -> 15:06).
 */
internal object LyraTimeSync {
    const val PrestageLeadMs = 15_000L
    const val DjAdaptivePrestageLeadMs = 30_000L
    const val MaxPrestageLeadMs = 45_000L
    const val MaxInlineRefreshes = 1
    const val TransitionGraceMs = 12_000L
    const val ClockDispatchDeadlineMs = 20_000L

    /** Adaptive lead before the next scheduled minute boundary so Fish (14-25s) finishes before onset. */
    fun adaptiveClockPrestageLeadMs(recentFirstByteMs: List<Long>, djMode: Boolean): Long {
        val base = if (djMode) DjAdaptivePrestageLeadMs else 30_000L
        val valid = recentFirstByteMs.filter { it in 100L..60_000L }.sorted()
        if (valid.isEmpty()) return 35_000L
        val p85 = valid[(valid.size * 85 + 99) / 100 - 1]
        return (p85 + 12_000L).coerceIn(base, MaxPrestageLeadMs)
    }

    /**
     * P06-A03: Strict minute-slot validation for DJ QORE Clock Only.
     * The announcement must fire within [targetSlotWallMs, targetSlotWallMs + 60_000L).
     * If preparation crosses into the next minute, discard rather than announcing stale time.
     */
    fun isSlotValidForDjClock(targetSlotWallMs: Long, nowWallMs: Long): Boolean =
        nowWallMs >= targetSlotWallMs && nowWallMs < targetSlotWallMs + 60_000L

    /**
     * Returns the upcoming clock slot wall-clock timestamp (ms) when we are within
     * [leadMs] before the next scheduled interval boundary, or null otherwise.
     */
    fun upcomingHourWallMs(
        wallMs: Long,
        intervalMinutes: Int,
        clockMode: Boolean,
        leadMs: Long = PrestageLeadMs,
    ): Long? {
        if (!clockMode || leadMs <= 0L) return null
        val interval = intervalMinutes.takeIf { it in HourSchedule.intervals } ?: return null
        val currentSlot = HourSchedule.clockSlot(wallMs, interval)
        val nextSlot = currentSlot + interval * 60_000L
        val untilNext = nextSlot - wallMs
        return if (untilNext in 1L..leadMs) nextSlot else null
    }

    /** True when the current wall-clock minute still matches [plannedMinute]. */
    fun isMinuteCurrent(plannedMinute: Long, nowWallMs: Long): Boolean =
        nowWallMs / 60_000L == plannedMinute

    /**
     * True when a due hour announcement crossed a minute boundary while preparing
     * or waiting for a vocal pause, and should be regenerated with the exact
     * current wall-clock minute instead of speaking a stale time or dropping it.
     */
    fun shouldRegenerateClock(
        plannedMinute: Long,
        nowWallMs: Long,
        pendingStillValid: Boolean,
        refreshCount: Int,
        maxRefreshes: Int = MaxInlineRefreshes,
    ): Boolean = pendingStillValid && refreshCount < maxRefreshes && !isMinuteCurrent(plannedMinute, nowWallMs)

    /** Renders the concise spoken clock string for any specific wall-clock timestamp. */
    fun shortClockFor(wallMs: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = wallMs }
        val hour12 = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        return LyraVoiceComposer.clock(hour12, cal.get(Calendar.MINUTE))
    }

    /** Renders the expressive clock phrase fragment for any specific wall-clock timestamp. */
    fun clockPhraseFor(wallMs: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = wallMs }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        return when {
            h == 1 && m == 0 -> "la una en punto"
            m == 0 -> "las ${if (h == 0) 12 else if (h > 12) h - 12 else h} en punto"
            h == 1 -> "la una y $m"
            else -> "las ${if (h == 0) 12 else if (h > 12) h - 12 else h} y $m"
        }
    }
}
