package com.mochyy.mochymusic.crossmix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 Objective B regression tests for bounded pair planning convergence,
 * multi-track session continuity, queue switches, and privacy-safe diagnostics.
 */
class CrossmixPlanningLedgerTest {

    @Test fun fiveConsecutiveOverlapsProgressThroughFullLifecycle() {
        val ledger = CrossmixPlanningLedger()
        var now = 1_000L
        for (i in 1..5) {
            val key = "track$i→track${i + 1}@$i#0"
            ledger.begin(key, now)
            assertEquals(DjPairStage.PREPARE, ledger.snapshot().stage)
            now += 120L
            ledger.mark(DjPairStage.PLANNED, now)
            assertEquals(DjPairStage.PLANNED, ledger.snapshot().stage)
            assertEquals(120L, ledger.snapshot().planningMs)
            now += 4_000L
            ledger.mark(DjPairStage.ARMED, now)
            now += 350L
            ledger.deckReady(now)
            assertEquals(4_470L, ledger.snapshot().deckReadyMs)
            ledger.completed()
            assertEquals(DjPairStage.OVERLAP, ledger.snapshot().stage)
            assertTrue(ledger.isTerminalFor(key))
            ledger.markRelease()
            assertEquals(DjPairStage.RELEASE, ledger.snapshot().stage)
            assertTrue(ledger.isTerminalFor(key))
            now += 60_000L
        }
        val snap = ledger.snapshot()
        assertEquals(5, snap.completed)
        assertEquals(0, snap.fallbacks)
        assertEquals(0, snap.unresolved)
        assertEquals(0, snap.exhausted)
    }

    @Test fun unresolvedPairRetriesWithBackoffThenExhaustsToFallbackNeverStuckInPreparing() {
        val ledger = CrossmixPlanningLedger(maxAttempts = 3, backoffMs = longArrayOf(1_500L, 4_000L, 8_000L))
        val pair = "technoA→technoB@1#0"
        var now = 10_000L

        // Attempt 1 returns unresolved
        ledger.begin(pair, now)
        ledger.unresolved(pair, "wait_interrupted", now + 200L)
        assertEquals(DjPairStage.UNRESOLVED, ledger.snapshot().stage)
        assertEquals(CrossmixPlanningLedger.Decision.SKIP, ledger.decide(pair, now + 1_000L))
        assertEquals(CrossmixPlanningLedger.Decision.RETRY, ledger.decide(pair, now + 1_700L))

        // Attempt 2 returns unresolved
        now += 1_700L
        ledger.begin(pair, now)
        assertEquals(2, ledger.snapshot().attempts)
        ledger.unresolved(pair, "crossmix_blocked", now + 100L)
        assertEquals(CrossmixPlanningLedger.Decision.SKIP, ledger.decide(pair, now + 3_000L))
        assertEquals(CrossmixPlanningLedger.Decision.RETRY, ledger.decide(pair, now + 4_100L))

        // Attempt 3 returns unresolved -> exhausted -> FALLBACK
        now += 4_100L
        ledger.begin(pair, now)
        assertEquals(3, ledger.snapshot().attempts)
        ledger.unresolved(pair, "ramp_aborted", now + 100L)
        assertEquals(CrossmixPlanningLedger.Decision.SKIP, ledger.decide(pair, now + 5_000L))
        assertEquals(CrossmixPlanningLedger.Decision.FALLBACK, ledger.decide(pair, now + 8_100L))
        assertEquals(DjPairStage.EXHAUSTED, ledger.snapshot().stage)
        assertTrue(ledger.isTerminalFor(pair))
        assertEquals(1, ledger.snapshot().exhausted)
        assertEquals(3, ledger.snapshot().unresolved)
        // Once exhausted, subsequent ticks do not loop
        assertEquals(CrossmixPlanningLedger.Decision.SKIP, ledger.decide(pair, now + 20_000L))
    }

    @Test fun electroReggaetonTechnoQueueSwitchResetsAttemptsImmediately() {
        val ledger = CrossmixPlanningLedger(maxAttempts = 3)
        // Electro pair exhausts
        val electro = "electro1→electro2@1#0"
        ledger.begin(electro, 1_000L)
        ledger.unresolved(electro, "early_return", 1_100L)
        ledger.begin(electro, 3_000L)
        ledger.unresolved(electro, "early_return", 3_100L)
        ledger.begin(electro, 8_000L)
        ledger.unresolved(electro, "early_return", 8_100L)
        assertEquals(CrossmixPlanningLedger.Decision.FALLBACK, ledger.decide(electro, 20_000L))
        assertEquals(DjPairStage.EXHAUSTED, ledger.snapshot().stage)

        // Queue switches to reggaeton -> fresh attempt 1, never stuck on electro
        val reggaeton = "reg1→reg2@1#0"
        ledger.begin(reggaeton, 25_000L)
        assertEquals(1, ledger.snapshot().attempts)
        assertEquals(DjPairStage.PREPARE, ledger.snapshot().stage)
        ledger.mark(DjPairStage.PLANNED, 25_080L)
        ledger.deckReady(25_400L)
        ledger.completed()
        ledger.markRelease()
        assertEquals(DjPairStage.RELEASE, ledger.snapshot().stage)

        // Queue switches to techno -> fresh attempt 1
        val techno = "tec1→tec2@1#0"
        ledger.begin(techno, 90_000L)
        assertEquals(1, ledger.snapshot().attempts)
        ledger.mark(DjPairStage.PLANNED, 90_060L)
        ledger.completed()
        assertEquals(2, ledger.snapshot().completed)
    }

    @Test fun failureReachesTerminalStateWithSpecificReasonAndNextPairResumes() {
        val ledger = CrossmixPlanningLedger()
        val failedPair = "a→b@1#0"
        ledger.begin(failedPair, 1_000L)
        ledger.fallback("incoming_load_error")
        ledger.fallbackResult(performed = false, reasonCode = "fallback_not_ready")
        val afterFail = ledger.snapshot()
        assertEquals(DjPairStage.FALLBACK, afterFail.stage)
        assertEquals("fallback_not_ready", afterFail.reason)
        assertEquals(1, afterFail.fallbacks)
        assertEquals(1, afterFail.fallbackSkipped)
        assertTrue(ledger.isTerminalFor(failedPair))

        // Next pair resumes cleanly
        val nextPair = "b→c@2#0"
        ledger.begin(nextPair, 50_000L)
        assertEquals(1, ledger.snapshot().attempts)
        assertEquals(null, ledger.snapshot().reason)
        ledger.mark(DjPairStage.PLANNED, 50_050L)
        ledger.completed()
        assertEquals(1, ledger.snapshot().completed)
    }

    @Test fun privateTextSanitizesFreeFormTitlesAndCredentials() {
        val diag = DjPairDiagnostics(
            stage = DjPairStage.FALLBACK,
            reason = "Secret Song Title (Remix) api_key=123",
            attempts = 2,
            planningMs = 95L,
            deckReadyMs = 420L,
            completed = 4,
            fallbacks = 1,
            unresolved = 1,
            exhausted = 0,
            fallbackPerformed = 1,
            fallbackSkipped = 0,
        )
        val text = diag.privateText()
        assertFalse(text.contains("Secret"))
        assertFalse(text.contains("api_key"))
        assertTrue(text.contains("pair=fallback"))
        assertTrue(text.contains("reason=—"))
        assertTrue(text.contains("plan_ms=95"))
        assertTrue(text.contains("deck_ready_ms=420"))
        assertTrue(text.contains("fallback(played/skipped)=1/0"))

        val valid = diag.copy(reason = "crossfade_fallback").privateText()
        assertTrue(valid.contains("reason=crossfade_fallback"))
    }

    @Test fun extendedThirtyFiveSyntheticHandoffsNeverStallOrLeakState() {
        val ledger = CrossmixPlanningLedger(maxAttempts = 3, backoffMs = longArrayOf(1_500L, 4_000L, 8_000L))
        val bpms = listOf(85, 95, 112, 126, 132, 140)
        var now = 1_000L
        var expectedCompleted = 0
        var expectedFallbacks = 0
        var expectedFallbackPlayed = 0
        var expectedFallbackSkipped = 0

        for (i in 0 until 35) {
            val outBpm = bpms[i % bpms.size]
            val inBpm = bpms[(i + 1) % bpms.size]
            val key = "syn_${i}_${outBpm}→syn_${i + 1}_${inBpm}@${i + 1}#0"
            ledger.begin(key, now)
            when (i % 7) {
                2 -> {
                    // Transient unresolved followed by clean retry & completion
                    ledger.unresolved(key, "wait_interrupted", now + 100L)
                    now += 2_000L
                    assertEquals(CrossmixPlanningLedger.Decision.RETRY, ledger.decide(key, now))
                    ledger.begin(key, now)
                    ledger.mark(DjPairStage.PLANNED, now + 60L)
                    ledger.deckReady(now + 300L)
                    ledger.completed()
                    ledger.markRelease()
                    expectedCompleted++
                }
                4 -> {
                    // Explicit fallback crossfade succeeds
                    ledger.fallback("insufficient_runway")
                    ledger.fallbackResult(performed = true, reasonCode = "crossfade_fallback")
                    expectedFallbacks++
                    expectedFallbackPlayed++
                }
                6 -> {
                    // Protected route / late deck B failure -> fallback skipped with explicit reason
                    ledger.fallback("incoming_not_ready")
                    ledger.fallbackResult(performed = false, reasonCode = "protected_route")
                    expectedFallbacks++
                    expectedFallbackSkipped++
                }
                else -> {
                    // Normal DJ overlap completion
                    ledger.mark(DjPairStage.PLANNED, now + 50L)
                    ledger.mark(DjPairStage.ARMED, now + 500L)
                    ledger.deckReady(now + 800L)
                    ledger.completed()
                    ledger.markRelease()
                    expectedCompleted++
                }
            }
            assertTrue("Pair $i must reach a terminal stage", ledger.isTerminalFor(key))
            now += 120_000L
        }

        val snap = ledger.snapshot()
        assertEquals(expectedCompleted, snap.completed)
        assertEquals(expectedFallbacks, snap.fallbacks)
        assertEquals(expectedFallbackPlayed, snap.fallbackPerformed)
        assertEquals(expectedFallbackSkipped, snap.fallbackSkipped)
        assertNotNull(snap.privateText())
    }
}
