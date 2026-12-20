package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class PlaybackWorkBudgetTest {
    @Test fun normalPlayback() { val b=PlaybackWorkBudget.policy(0,false); assertTrue(b.metadataReserve); assertEquals(4,b.studioSearches); assertTrue(b.extraPrefetch) }
    @Test fun batterySaver() { val b=PlaybackWorkBudget.policy(0,true); assertFalse(b.extraPrefetch); assertEquals(1,b.parallelSearches); assertFalse(b.metadataReserve) }
    @Test fun moderateThermal() { val b=PlaybackWorkBudget.policy(2,false); assertEquals(2,b.studioSearches); assertEquals(15000L,b.scanIntervalMs) }
    @Test fun severeThermal() { val b=PlaybackWorkBudget.policy(3,false); assertEquals(0,b.studioSearches); assertFalse(PlaybackWorkBudget.scanAllowed(true,true,b)) }
    @Test fun pausedAndBuffering() { val b=PlaybackWorkBudget.policy(0,false); assertFalse(PlaybackWorkBudget.scanAllowed(false,true,b)); assertFalse(PlaybackWorkBudget.scanAllowed(true,false,b)); assertTrue(PlaybackWorkBudget.scanAllowed(true,true,b)) }
    @org.junit.Test fun optionalBudgetSnapshotExpiresAndHandlesClockReset() {
        org.junit.Assert.assertFalse(PlaybackWorkBudget.refreshDue(1999, 1000))
        org.junit.Assert.assertTrue(PlaybackWorkBudget.refreshDue(2000, 1000))
        org.junit.Assert.assertTrue(PlaybackWorkBudget.refreshDue(10, 1000))
    }
    @Test fun heatIsHonouredImmediately() { org.junit.Assert.assertEquals(3, PlaybackWorkBudget.stableThermal(0, 3, 100, 0)) }
    @Test fun recoveryWaitsForCooldown() { org.junit.Assert.assertEquals(3, PlaybackWorkBudget.stableThermal(3, 0, 10_000, 0)) }
    @Test fun recoveryIsOneLevelAtATime() {
        org.junit.Assert.assertEquals(2, PlaybackWorkBudget.stableThermal(3, 0, 31_000, 0))
        org.junit.Assert.assertEquals(0, PlaybackWorkBudget.stableThermal(0, 0, 31_000, 0))
    }
    @Test fun clockGoingBackwardsDoesNotFreezeRecovery() { org.junit.Assert.assertEquals(1, PlaybackWorkBudget.stableThermal(2, 0, 5, 1000)) }
}
