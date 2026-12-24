package com.mochyy.mochymusic.playback.dj

/**
 * Smart speech intervention timing and priority arbitration policy.
 * Coordinates native acoustic vocal-pause evidence with bounded waiting windows
 * and explicit intervention priorities so Lyra avoids talking over vocals
 * without waiting indefinitely or starving higher-priority announcements.
 */
internal object LyraSmartSpeech {
    enum class Priority(val rank: Int) {
        CRITICAL(0),
        HIGH(1),
        MEDIUM(2),
        NORMAL(3),
    }

    /** Maps each intervention to its priority tier. */
    fun priorityOf(kind: FmIntervention, opening: Boolean = false): Priority = when {
        opening || kind == FmIntervention.GREETING -> Priority.CRITICAL
        kind == FmIntervention.SONG || kind == FmIntervention.HOUR -> Priority.HIGH
        kind == FmIntervention.CONTEXT || kind == FmIntervention.FACT -> Priority.MEDIUM
        else -> Priority.NORMAL
    }

    /**
     * Bounded maximum time (ms) Lyra waits for an instrumental pause/bridge/ending
     * before applying the user's configured intervention mode cleanly.
     */
    fun maxVocalWaitMs(kind: FmIntervention): Long = when (kind) {
        FmIntervention.HOUR -> FmLyraReliability.ClockPreferenceMs
        FmIntervention.CONTEXT, FmIntervention.FACT -> 12_000L
        FmIntervention.WEATHER, FmIntervention.NEWS -> 15_000L
        FmIntervention.SONG, FmIntervention.GREETING -> 0L
    }

    /**
     * True when adaptive mode detects active vocals ([acousticQuiet] == false)
     * and the pending intervention is still within its bounded wait window.
     */
    fun shouldDeferForVocals(
        kind: FmIntervention,
        mode: String,
        acousticQuiet: Boolean?,
        dueAgeMs: Long,
    ): Boolean {
        val limit = maxVocalWaitMs(kind)
        return limit > 0L && mode == "adaptive" && acousticQuiet == false && dueAgeMs in 0 until limit
    }

    /**
     * Selects the best periodic intervention from [eligible] using priority tier
     * first, while allowing older items that have waited beyond [agingBoostMs]
     * to avoid indefinite starvation.
     */
    fun selectPeriodic(
        eligible: List<FmIntervention>,
        since: Map<FmIntervention, Long>,
        now: Long,
        agingBoostMs: Long = 30_000L,
    ): FmIntervention? {
        if (eligible.isEmpty()) return null
        return eligible.minWithOrNull(
            compareBy<FmIntervention> { kind ->
                val baseRank = priorityOf(kind).rank
                val age = (now - (since[kind] ?: now)).coerceAtLeast(0L)
                // Aging can lift a waiting item by at most one tier, never above CRITICAL.
                if (age >= agingBoostMs && baseRank > Priority.HIGH.rank) baseRank - 1 else baseRank
            }.thenBy { since[it] ?: now }
                .thenBy { it.ordinal },
        )
    }
}
