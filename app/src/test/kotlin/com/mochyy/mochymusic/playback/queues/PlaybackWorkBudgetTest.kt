package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class PlaybackWorkBudgetTest {
    @Test fun normalPlayback() { val b=PlaybackWorkBudget.policy(0,false); assertTrue(b.metadataReserve); assertEquals(4,b.studioSearches); assertTrue(b.extraPrefetch) }
    @Test fun batterySaver() { val b=PlaybackWorkBudget.policy(0,true); assertFalse(b.extraPrefetch); assertEquals(1,b.parallelSearches); assertFalse(b.metadataReserve) }
    @Test fun moderateThermal() { val b=PlaybackWorkBudget.policy(2,false); assertEquals(2,b.studioSearches); assertEquals(15000L,b.scanIntervalMs) }
    @Test fun severeThermal() { val b=PlaybackWorkBudget.policy(3,false); assertEquals(0,b.studioSearches); assertFalse(PlaybackWorkBudget.scanAllowed(true,true,b)) }
    @Test fun lightThermalRestrictsSpeculationWithoutChangingRankingOrLyra() {
        val normal = PlaybackWorkBudget.policy(0, false)
        val light = PlaybackWorkBudget.policy(1, false)
        assertTrue(normal.audioPrefetch)
        assertFalse(light.audioPrefetch)
        assertTrue(light.extraPrefetch)
        assertTrue(light.metadataReserve)
        assertEquals(1, light.parallelSearches)
        assertTrue(light.studioSearches > 0)
        assertTrue(light.scanIntervalMs > normal.scanIntervalMs)
    }

    @Test fun saverAndMoreSevereHeatKeepAudioPrefetchDisabled() {
        assertFalse(PlaybackWorkBudget.policy(0, true).audioPrefetch)
        assertFalse(PlaybackWorkBudget.policy(1, true).audioPrefetch)
        assertFalse(PlaybackWorkBudget.policy(2, false).audioPrefetch)
        assertFalse(PlaybackWorkBudget.policy(3, false).audioPrefetch)
    }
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

    @Test fun prolongedHeatDoesNotCountAsCooldown() {
        val recovery = PlaybackWorkBudget.ThermalRecovery()
        assertEquals(3, recovery.update(3, 0))
        assertEquals(3, recovery.update(3, 120_000))
        assertEquals(3, recovery.update(0, 121_000))
        assertEquals(3, recovery.update(0, 150_999))
        assertEquals(2, recovery.update(0, 151_000))
        assertEquals(2, recovery.update(0, 180_999))
        assertEquals(1, recovery.update(0, 181_000))
    }

    @Test fun renewedHeatRestartsCooldown() {
        val recovery = PlaybackWorkBudget.ThermalRecovery()
        assertEquals(2, recovery.update(2, 0))
        assertEquals(2, recovery.update(0, 10_000))
        assertEquals(2, recovery.update(2, 30_000))
        assertEquals(2, recovery.update(0, 31_000))
        assertEquals(2, recovery.update(0, 60_999))
        assertEquals(1, recovery.update(0, 61_000))
    }

    @Test fun advisorySignalsRespectInvalidValuesAndOnlyGuardOptionalWork() {
        assertNull(PlaybackWorkBudget.validHeadroom(Float.NaN))
        assertNull(PlaybackWorkBudget.validHeadroom(-1f))
        assertNull(PlaybackWorkBudget.validBatteryCelsius(Int.MIN_VALUE))
        assertFalse(PlaybackWorkBudget.advisoryLight(null, null, null))
        assertTrue(PlaybackWorkBudget.advisoryLight(null, 39.8f, null))
        assertTrue(PlaybackWorkBudget.advisoryLight(.8f, 35f, null))
        assertFalse(PlaybackWorkBudget.advisoryLight(.79f, 38f, 0f))
        val light = PlaybackWorkBudget.policy(1, false)
        assertTrue(light.metadataReserve)
        assertFalse(light.audioPrefetch)
    }

    @Test fun advisoryRefreshAndBatteryTrendAreBounded() {
        assertTrue(PlaybackWorkBudget.advisoryRefreshDue(0L, null))
        assertFalse(PlaybackWorkBudget.advisoryRefreshDue(14_999L, 0L))
        assertTrue(PlaybackWorkBudget.advisoryRefreshDue(15_000L, 0L))
        assertNull(PlaybackWorkBudget.batteryRise(10_000L, 0L, 39f, 38f))
        assertNull(PlaybackWorkBudget.batteryRise(61_000L, 0L, 39f, 38f))
        assertNull(PlaybackWorkBudget.batteryRise(15_000L, 0L, 39f, null))
        val rise = PlaybackWorkBudget.batteryRise(15_000L, 0L, 39f, 38.5f)
        assertEquals(.5f, rise!!, .001f)
        assertTrue(PlaybackWorkBudget.advisoryLight(null, 39f, rise))
        assertFalse(PlaybackWorkBudget.advisoryLight(null, 39f, .2f))
    }

    @Test fun missingObservationDoesNotCountAsCooldown() {
        val recovery = PlaybackWorkBudget.ThermalRecovery()
        assertEquals(1, recovery.update(1, 0L))
        assertEquals(1, recovery.update(0, 5_000L))
        recovery.restartCooldown()
        assertEquals(1, recovery.update(0, 90_000L))
        assertEquals(1, recovery.update(0, 119_999L))
        assertEquals(0, recovery.update(0, 120_000L))
    }
}
