package com.mochyy.mochymusic.ui.player.video

import org.junit.Assert.*
import org.junit.Test

class VisualSourceLeaseTest {
    private val key = VisualPlaybackKey("synthetic", "original-visual", 1L, 1L)

    @Test fun transientTimeoutsNeverClaimResolver() {
        val lease = VisualSourceLease()
        for (code in listOf(2000, 2001, 2002, 2004)) {
            val status = if (code == 2004) 503 else null
            assertEquals(VideoRecoveryPolicy.ErrorDisposition.RECOVERABLE_NETWORK,
                VideoRecoveryPolicy.classifyError(code, status))
            assertFalse(lease.claimRenewal(false))
        }
        repeat(3) { assertTrue(lease.claimSameSourceRetry()) }
        assertFalse(lease.claimSameSourceRetry())
        assertTrue(lease.claimRenewal(true))
        assertFalse(lease.claimRenewal(true))
    }

    @Test fun knownExpiryMayRenewOnceAndPermissionErrorDoesNot() {
        assertEquals(VideoRecoveryPolicy.ErrorDisposition.TERMINAL,
            VideoRecoveryPolicy.classifyError(2004, 403))
        assertEquals(VideoRecoveryPolicy.ErrorDisposition.RENEW_SOURCE,
            VideoRecoveryPolicy.classifyError(2004, 403, sourceExpired = true))
        assertEquals(VideoRecoveryPolicy.ErrorDisposition.RENEW_SOURCE,
            VideoRecoveryPolicy.classifyError(2004, 410))
        assertEquals(VideoRecoveryPolicy.ErrorDisposition.RECOVERABLE_NETWORK,
            VideoRecoveryPolicy.classifyError(2004))
        val lease = VisualSourceLease()
        assertTrue(lease.claimRenewal(true))
        repeat(10) { assertFalse(lease.claimRenewal(true)) }
    }

    @Test fun remountsAndOverlayShareOneBudget() {
        val registry = VisualSourceLeases()
        val background = registry.get(key)
        assertTrue(background.claimRenewal(true))
        val fullscreen = registry.get(key)
        assertSame(background, fullscreen)
        assertFalse(fullscreen.claimRenewal(true))
        fullscreen.exhaust()
        assertTrue(registry.get(key).exhausted)
        assertFalse(registry.get(key).claimSameSourceRetry())
    }

    @Test fun genuineNewOccurrenceOrManualSelectionRearmsButNotSameSongRecomposition() {
        val registry = VisualSourceLeases()
        registry.get(key).exhaust()
        assertTrue(registry.get(key).exhausted)
        assertTrue(registry.get(key.copy(occurrence = 2L)).claimRenewal(true))
        assertTrue(registry.get(key.copy(selectionRevision = 2L)).claimRenewal(true))
        assertTrue(registry.get(key.copy(songId = "next")).claimRenewal(true))
    }

    @Test fun movingPlaybackClockWithoutRenderedFramesIsNotVerifiedRecovery() {
        assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(90_000, 92_000, 0, 180_000))
        assertFalse(VideoRecoveryPolicy.progressedAfterRecovery(135_000, 137_000, 0, 180_000))
        assertTrue(VideoRecoveryPolicy.progressedAfterRecovery(90_000, 92_000, 20, 180_000))
    }

    @Test fun longerVideoKeepsItsOwnClockAndNewOccurrenceStartsAtZero() {
        val checkpoints = VisualPlaybackCheckpoint()
        checkpoints.save(key, 135_000)
        assertEquals(135_000L, VideoRecoveryPolicy.independentStart(checkpoints.position(key)!!, 2_400_000))
        assertNull(checkpoints.position(key.copy(occurrence = 2L)))
    }

    @Test fun deadRenewedSourceExhaustsWithoutAnotherResolver() {
        val lease = VisualSourceLease()
        assertTrue(lease.claimRenewal(true))
        assertTrue(VideoRecoveryPolicy.isSameDeadSource(setOf("local-a"), setOf("local-a")))
        lease.exhaust()
        assertFalse(lease.claimRenewal(true))
        assertFalse(lease.claimSameSourceRetry())
    }
}
