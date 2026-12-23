package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test

class NativeAnalysisRetryGateTest {
    @Test fun optionalRetryIsSourceScopedTemporaryAndNeverBlocksEditor() {
        val gate = NativeAnalysisRetryGate(cooldownMs = 12_000L)
        gate.interrupted("old-source", 100L)
        assertFalse(gate.allows("old-source", 12_099L, false))
        assertTrue(gate.allows("new-source", 110L, false))
        assertTrue(gate.allows("old-source", 110L, true))
        assertFalse(gate.allows("old-source", 111L, false))
        assertTrue(gate.allows("old-source", 12_100L, false))
    }

    @Test fun successAndClockResetClearTemporaryFailure() {
        val gate = NativeAnalysisRetryGate()
        gate.interrupted("source", 100L)
        gate.completed("source")
        assertTrue(gate.allows("source", 101L, false))
        gate.interrupted("source", 1000L)
        assertTrue(gate.allows("source", 999L, false))
    }

    @Test fun retryEntriesAreBoundedByCapacity() {
        val gate = NativeAnalysisRetryGate(capacity = 2)
        gate.interrupted("a", 0L)
        gate.interrupted("b", 0L)
        gate.interrupted("c", 0L)
        assertTrue(gate.allows("a", 1L, false))
        assertFalse(gate.allows("b", 1L, false))
        assertFalse(gate.allows("c", 1L, false))
    }
}
