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
    const val MaxInlineRefreshes = 1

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
