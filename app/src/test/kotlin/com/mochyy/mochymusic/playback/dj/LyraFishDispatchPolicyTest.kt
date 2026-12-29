package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LyraFishDispatchPolicyTest {
    @Test fun stageAndForegroundReserveAtomically() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger()
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (0..1).map {
                pool.submit<Long?> {
                    ready.countDown()
                    check(go.await(2, TimeUnit.SECONDS))
                    ledger.reserve("song:entry", "exact-identity")
                }
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            go.countDown()
            assertEquals(1, results.count { it.get(2, TimeUnit.SECONDS) != null })
            assertEquals(0L, ledger.snapshot().dispatchedRequests)
            assertEquals(1L, ledger.snapshot().duplicateBlockedCount)
        } finally { pool.shutdownNow() }
    }

    @Test fun unsentCancellationDoesNotChargeOrConsumeRetry() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger()
        repeat(3) {
            val t = checkNotNull(ledger.reserve("event", "identity"))
            ledger.recordAborted(t)
            ledger.recordAborted(t)
        }
        assertEquals(0L, ledger.snapshot().dispatchedUtf8Bytes)
        assertEquals(3L, ledger.snapshot().cancelledBeforeSendCount)
        val first = checkNotNull(ledger.reserve("event", "identity"))
        ledger.recordDispatched(first, "Canción")
        ledger.recordAborted(first)
        val retry = checkNotNull(ledger.reserve("event", "identity"))
        ledger.recordDispatched(retry, "Canción")
        ledger.recordAborted(retry)
        assertNull(ledger.reserve("event", "identity"))
        assertEquals(2L, ledger.snapshot().cancelledAfterSendCount)
        assertEquals(2L * "Canción".toByteArray(Charsets.UTF_8).size, ledger.snapshot().dispatchedUtf8Bytes)
    }

    @Test fun multipartSeparateFinalIdentityAndOrdinalWhileAudibleCannotRepeat() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger()
        val first = checkNotNull(ledger.reserve("event", "part-a", 0))
        val second = checkNotNull(ledger.reserve("event", "part-b", 1))
        assertNull(ledger.reserve("event", "part-a", 1))
        ledger.recordDispatched(first, "Hola")
        ledger.recordDispatched(second, "Canción")
        ledger.recordReady(first)
        ledger.recordReady(second)
        ledger.recordAudible(first)
        ledger.recordAborted(second)
        assertNull(ledger.reserve("event", "changed-a", 0))
        val retry = checkNotNull(ledger.reserve("event", "changed-b", 1))
        ledger.recordDispatched(retry, "Tema")
        ledger.recordReady(retry)
        ledger.recordAudible(retry)
        ledger.recordAborted(retry)
        assertNull(ledger.reserve("event", "changed-b", 1))
        assertEquals(3L, ledger.snapshot().dispatchedRequests)
        assertEquals(2L, ledger.snapshot().audibleCount)
        assertEquals(1L, ledger.snapshot().discardedCount)
        assertNotNull(ledger.reserve("next-event", "part-a", 0))
    }

    @Test fun lateTransportCompletionIsAccountedExactlyOnceAfterCancellation() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger()
        val t = checkNotNull(ledger.reserve("event", "identity"))
        ledger.recordAborted(t)
        assertEquals(1L, ledger.snapshot().cancelledBeforeSendCount)
        ledger.recordDispatched(t, "Ñ")
        ledger.recordDispatched(t, "ignored duplicate")
        ledger.recordReady(t)
        ledger.recordAudible(t)
        assertEquals(1L, ledger.snapshot().dispatchedRequests)
        assertEquals(2L, ledger.snapshot().dispatchedUtf8Bytes)
        assertEquals(0L, ledger.snapshot().cancelledBeforeSendCount)
        assertEquals(1L, ledger.snapshot().cancelledAfterSendCount)
        assertEquals(0L, ledger.snapshot().audibleCount)
    }

    @Test fun boundedLedgerRetainsActiveReservation() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger(maxActiveEvents = 1)
        val t = checkNotNull(ledger.reserve("first", "identity"))
        assertNull(ledger.reserve("second", "identity"))
        ledger.recordDispatched(t, "Hola")
        ledger.recordReady(t)
        assertNull(ledger.reserve("second", "identity"))
        ledger.recordAudible(t)
        assertNotNull(ledger.reserve("second", "identity"))
    }
}
