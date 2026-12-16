package com.mochyy.mochymusic.playback.audio

import org.junit.Assert.*
import org.junit.Test

class HiFiPreloadPolicyTest {
    @Test fun normalBudgetAllowsPreload() {
        assertTrue(HiFiPreloadPolicy.allowExtraWork(true,false,false,false))
    }
    @Test fun offlineBlocksPreload() {
        assertFalse(HiFiPreloadPolicy.allowExtraWork(true,true,false,false))
    }
    @Test fun saverOrThermalPressureBlocksExtraWork() {
        assertFalse(HiFiPreloadPolicy.allowExtraWork(true,false,true,false))
        assertFalse(HiFiPreloadPolicy.allowExtraWork(false,false,false,false))
    }
    @Test fun meteredNetworkBlocksExtraWork() {
        assertFalse(HiFiPreloadPolicy.allowExtraWork(true,false,false,true))
    }
    @Test fun externalCrossmixGetsMoreTime() {
        assertEquals(25000.0,HiFiPreloadPolicy.armLeadMs(true,true,false),0.0)
    }
    @Test fun customAndNativePreserveTiming() {
        assertEquals(9000.0,HiFiPreloadPolicy.armLeadMs(true,true,true),0.0)
        assertEquals(9000.0,HiFiPreloadPolicy.armLeadMs(false,true,false),0.0)
        assertEquals(9000.0,HiFiPreloadPolicy.armLeadMs(true,false,false),0.0)
    }
    @Test fun regularExternalPlaylistHasBoundedPreload() {
        assertEquals(3000000L,HiFiPreloadPolicy.playlistPreloadUs(true,true,true,false,false))
    }
    @Test fun pausedAndTransitioningAndRepeatOneDoNotPreload() {
        assertEquals(0L,HiFiPreloadPolicy.playlistPreloadUs(true,true,false,false,false))
        assertEquals(0L,HiFiPreloadPolicy.playlistPreloadUs(true,true,true,true,false))
        assertEquals(0L,HiFiPreloadPolicy.playlistPreloadUs(true,true,true,false,true))
        assertEquals(0L,HiFiPreloadPolicy.playlistPreloadUs(false,true,true,false,false))
        assertEquals(0L,HiFiPreloadPolicy.playlistPreloadUs(true,false,true,false,false))
    }
}
