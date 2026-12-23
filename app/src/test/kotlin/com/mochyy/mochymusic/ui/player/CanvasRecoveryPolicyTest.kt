package com.mochyy.mochymusic.ui.player

import org.junit.Assert.*
import org.junit.Test

class CanvasRecoveryPolicyTest {
    @Test fun primaryAndDistinctAlternativePrecedeLastRetry() {
        val plan = CanvasRecoveryPolicy.attempts("primary.m3u8", "backup.mp4")
        assertEquals(listOf("primary.m3u8", "backup.mp4", "backup.mp4"), plan.map { it.url })
        assertFalse(plan.first().fallbackMime)
        assertTrue(plan[1].fallbackMime)
    }
    @Test fun sameOrMissingAlternativeDoesNotMultiplyRequests() {
        assertEquals(2, CanvasRecoveryPolicy.attempts("clip", "clip").size)
        assertEquals(2, CanvasRecoveryPolicy.attempts("clip", null).size)
        assertEquals(2, CanvasRecoveryPolicy.attempts(null, "clip").size)
    }
    @Test fun absentBlankUrlsNeverStartDecoder() {
        assertTrue(CanvasRecoveryPolicy.attempts(" ", null).isEmpty())
    }
    @Test fun extensionlessRetryChangesContainerHint() {
        val attempts = CanvasRecoveryPolicy.attempts("clip", null)
        assertNotEquals(attempts[0].fallbackMime, attempts[1].fallbackMime)
        assertEquals(attempts[0].url, attempts[1].url)
    }
    @Test fun refreshProviderLookupOnlyOnce() {
        assertTrue(CanvasRecoveryPolicy.canRefreshLookup(0))
        assertFalse(CanvasRecoveryPolicy.canRefreshLookup(1))
        assertFalse(CanvasRecoveryPolicy.canRefreshLookup(2))
    }
}
