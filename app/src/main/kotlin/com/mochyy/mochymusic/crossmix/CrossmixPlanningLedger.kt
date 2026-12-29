package com.mochyy.mochymusic.crossmix

/** Stage of the single track pair DJ QORE is currently preparing. Never contains titles. */
enum class DjPairStage { IDLE, SELECT, PREPARE, PLANNED, ARMED, OVERLAP, RELEASE, FALLBACK, UNRESOLVED, EXHAUSTED }

/** Privacy-safe, machine-token-only diagnostics for the pair DJ QORE is working on (3.5.10). */
data class DjPairDiagnostics(
    val stage: DjPairStage = DjPairStage.IDLE,
    val reason: String? = null,
    val attempts: Int = 0,
    val planningMs: Long? = null,
    val deckReadyMs: Long? = null,
    val completed: Int = 0,
    val fallbacks: Int = 0,
    val unresolved: Int = 0,
    val exhausted: Int = 0,
    val fallbackPerformed: Int = 0,
    val fallbackSkipped: Int = 0,
) {
    fun privateText(): String = buildString {
        append("pair=").append(stage.name.lowercase())
        append(" reason=").append(reason?.takeIf { it.matches(Token) } ?: "—")
        append(" attempts=").append(attempts)
        append(" plan_ms=").append(planningMs?.toString() ?: "—")
        append(" deck_ready_ms=").append(deckReadyMs?.toString() ?: "—")
        append(" outcomes(done/fallback/unresolved/exhausted)=")
            .append(completed).append('/').append(fallbacks).append('/').append(unresolved).append('/').append(exhausted)
        append(" fallback(played/skipped)=").append(fallbackPerformed).append('/').append(fallbackSkipped)
    }

    private companion object { val Token = Regex("[a-z0-9_]{1,40}") }
}

/**
 * Bounded bookkeeping for the pair DJ QORE plans. A pair whose preparation ends without a mix,
 * without a fallback and without a deliberate stop is *unresolved*: it is retried a few times
 * with backoff and then handed to the normal crossfade fallback, so a pair can never stay in
 * "Preparing" forever and the next pair always gets a fresh plan. Time is injected for tests.
 */
class CrossmixPlanningLedger(
    private val maxAttempts: Int = 3,
    private val backoffMs: LongArray = longArrayOf(1_500L, 4_000L, 8_000L),
) {
    enum class Decision { SKIP, RETRY, FALLBACK }

    private var key: String? = null
    private var stage = DjPairStage.IDLE
    private var reason: String? = null
    private var attempts = 0
    private var retryAt = 0L
    private var startedAt = 0L
    private var plannedAt = 0L
    private var deckReadyAt = 0L
    private var completed = 0
    private var fallbacks = 0
    private var unresolved = 0
    private var exhausted = 0
    private var fallbackPerformed = 0
    private var fallbackSkipped = 0

    /** A planning attempt starts for [pairKey]; a different pair resets the entry (never accumulates). */
    @Synchronized fun begin(pairKey: String, now: Long) {
        if (key != pairKey) {
            key = pairKey
            attempts = 0
        }
        attempts++
        stage = DjPairStage.PREPARE
        reason = null
        retryAt = 0L
        startedAt = now
        plannedAt = 0L
        deckReadyAt = 0L
    }

    @Synchronized fun mark(newStage: DjPairStage, now: Long) {
        stage = newStage
        if (newStage == DjPairStage.PLANNED && plannedAt == 0L) plannedAt = now
        if (newStage == DjPairStage.ARMED && deckReadyAt != 0L) deckReadyAt = 0L
    }

    @Synchronized fun deckReady(now: Long) { if (deckReadyAt == 0L) deckReadyAt = now }

    @Synchronized fun completed() {
        stage = DjPairStage.OVERLAP
        reason = null
        completed++
    }

    @Synchronized fun markRelease() {
        if (stage == DjPairStage.OVERLAP) stage = DjPairStage.RELEASE
    }

    @Synchronized fun isTerminalFor(pairKey: String): Boolean =
        key == pairKey && (stage == DjPairStage.OVERLAP || stage == DjPairStage.RELEASE ||
            stage == DjPairStage.FALLBACK || stage == DjPairStage.EXHAUSTED)

    @Synchronized fun fallback(reasonCode: String) {
        stage = DjPairStage.FALLBACK
        reason = reasonCode
        fallbacks++
    }

    /** The preparation returned without mixing and without any fallback: retry later, bounded. */
    @Synchronized fun unresolved(pairKey: String, reasonCode: String, now: Long) {
        if (key != pairKey) return
        stage = DjPairStage.UNRESOLVED
        reason = reasonCode
        unresolved++
        retryAt = now + backoffMs[(attempts - 1).coerceIn(0, backoffMs.lastIndex)]
    }

    @Synchronized fun decide(pairKey: String, now: Long): Decision {
        if (key != pairKey || stage != DjPairStage.UNRESOLVED) return Decision.SKIP
        if (now < retryAt) return Decision.SKIP
        if (attempts >= maxAttempts) {
            stage = DjPairStage.EXHAUSTED
            exhausted++
            return Decision.FALLBACK
        }
        return Decision.RETRY
    }

    @Synchronized fun fallbackResult(performed: Boolean, reasonCode: String?) {
        if (performed) fallbackPerformed++ else fallbackSkipped++
        if (reasonCode != null) reason = reasonCode
    }

    @Synchronized fun reset() {
        key = null
        stage = DjPairStage.IDLE
        reason = null
        attempts = 0
        retryAt = 0L
    }

    @Synchronized fun snapshot(): DjPairDiagnostics = DjPairDiagnostics(
        stage, reason, attempts,
        planningMs = if (plannedAt > 0L) plannedAt - startedAt else null,
        deckReadyMs = if (deckReadyAt > 0L && startedAt > 0L) deckReadyAt - startedAt else null,
        completed = completed, fallbacks = fallbacks, unresolved = unresolved, exhausted = exhausted,
        fallbackPerformed = fallbackPerformed, fallbackSkipped = fallbackSkipped,
    )
}
