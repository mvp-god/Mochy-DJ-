package com.mochyy.mochymusic.playback.audio

import org.junit.Assert.*
import org.junit.Test

class SmartBufferPolicyTest {
    private val normal = SmartBufferPolicy.Environment(
        extraBudget = true, offline = false, dataSaver = false, metered = false,
        energySaver = false, connected = true, lowMemory = false, lowRamDevice = false,
        downstreamKbps = 30_000,
    )

    @Test fun resourcePressureAlwaysWinsOverFastNetwork() {
        listOf(
            normal.copy(extraBudget = false),
            normal.copy(offline = true),
            normal.copy(dataSaver = true),
            normal.copy(metered = true),
            normal.copy(energySaver = true),
            normal.copy(connected = false),
            normal.copy(lowMemory = true),
        ).forEach { env ->
            assertFalse(SmartBufferPolicy.allowOptionalWork(env))
            assertFalse(SmartBufferPolicy.allowExtraNeighbours(env))
            assertEquals(0L, SmartBufferPolicy.playlistDurationUs(env, true, 320_000L))
        }
    }

    @Test fun playbackBufferMustComeFirst() {
        assertFalse(SmartBufferPolicy.foregroundBuffered(2_999, false))
        assertTrue(SmartBufferPolicy.foregroundBuffered(3_000, false))
        assertTrue(SmartBufferPolicy.foregroundBuffered(100, true))
        assertEquals(0L, SmartBufferPolicy.playlistDurationUs(normal, false, 320_000L))
    }

    @Test fun stableNetworkPreservesExistingPreloadCap() {
        assertEquals(3_000_000L, SmartBufferPolicy.playlistDurationUs(normal, true, 320_000L))
        assertTrue(SmartBufferPolicy.allowExtraNeighbours(normal))
    }

    @Test fun insufficientLinkDisablesPreloadAndUnknownLinkUsesConservativeDuration() {
        assertEquals(0L, SmartBufferPolicy.playlistDurationUs(normal.copy(downstreamKbps = 900), true, 512_000L))
        assertEquals(1_000_000L, SmartBufferPolicy.playlistDurationUs(normal.copy(downstreamKbps = 1400), true, 512_000L))
        assertEquals(1_000_000L, SmartBufferPolicy.playlistDurationUs(normal.copy(downstreamKbps = null), true, null))
        assertFalse(SmartBufferPolicy.allowExtraNeighbours(normal.copy(downstreamKbps = null)))
    }

    @Test fun highBitrateAndLowRamReduceOnlySpeculativeDuration() {
        val highRate = 4_000_000L
        assertEquals(2_000_000L, SmartBufferPolicy.playlistDurationUs(normal, true, highRate))
        val lowRam = normal.copy(lowRamDevice = true)
        assertEquals(1_000_000L, SmartBufferPolicy.playlistDurationUs(lowRam, true, highRate))
        assertFalse(SmartBufferPolicy.allowExtraNeighbours(lowRam))
    }

    @Test fun directCacheWarmupNeedsForegroundAndEnoughEstimatedCapacity() {
        assertTrue(SmartBufferPolicy.allowNativeWarmup(normal, true, 320_000L))
        assertFalse(SmartBufferPolicy.allowNativeWarmup(normal, false, 320_000L))
        assertFalse(SmartBufferPolicy.allowNativeWarmup(normal.copy(downstreamKbps = 2_000), true, 1_000_000L))
        assertFalse(SmartBufferPolicy.allowNativeWarmup(normal.copy(downstreamKbps = null), true, 320_000L))
        assertFalse(SmartBufferPolicy.allowNativeWarmup(normal.copy(energySaver = true), true, 320_000L))
    }

    @Test fun advisoryLightStillAdmitsConfirmedDeckWhenForegroundIsBuffered() {
        val light = normal.copy(extraBudget = false, confirmedDeckBudget = true)
        assertFalse(SmartBufferPolicy.allowNativeWarmup(light, true, 320_000L))
        assertTrue(SmartBufferPolicy.allowConfirmedDeck(light, foregroundBuffered = true, sourceLocal = false))
        assertFalse(SmartBufferPolicy.allowConfirmedDeck(light, foregroundBuffered = false, sourceLocal = false))
        assertFalse(SmartBufferPolicy.allowConfirmedDeck(light.copy(confirmedDeckBudget = false), true, false))
        assertFalse(SmartBufferPolicy.allowConfirmedDeck(light.copy(lowMemory = true), true, true))
    }

    @Test fun confirmedDeckHonorsNetworkLimitsButAllowsLocalMedia() {
        listOf(normal.copy(offline = true), normal.copy(dataSaver = true), normal.copy(metered = true),
            normal.copy(connected = false)).forEach { environment ->
            assertFalse(SmartBufferPolicy.allowConfirmedDeck(environment, true, false))
            assertTrue(SmartBufferPolicy.allowConfirmedDeck(environment, true, true))
        }
    }

    @Test fun extremeBitrateCannotOverflowOrBreakBound() {
        val invalidRates = listOf(null, 0L, -1L, Long.MAX_VALUE)
        invalidRates.forEach { rate ->
            val duration = SmartBufferPolicy.playlistDurationUs(normal, true, rate)
            assertTrue(duration in 0L..HiFiPreloadPolicy.PlaylistPreloadUs)
        }
    }
}
