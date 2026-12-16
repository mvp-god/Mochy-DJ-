package com.mochyy.mochymusic.backend

import com.mochyy.mochymusic.module.IntegrationCapability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntegrationRoutingPolicyTest {
    @Test fun importCapabilitiesAreNotAudioOrRecommendations() {
        val caps = setOf(IntegrationCapability.Playlists, IntegrationCapability.Albums,
            IntegrationCapability.LikedSongs, IntegrationCapability.LinkCopy,
            IntegrationCapability.LinkResolve, IntegrationCapability.Canvas)
        assertTrue(IntegrationRoutingPolicy.allows(caps, IntegrationCapability.LinkCopy))
        assertTrue(IntegrationRoutingPolicy.allows(caps, IntegrationCapability.LinkResolve))
        assertFalse(IntegrationRoutingPolicy.allows(caps, IntegrationCapability.Playback))
        assertFalse(IntegrationRoutingPolicy.allows(caps, IntegrationCapability.Search))
        assertFalse(IntegrationRoutingPolicy.allows(caps, IntegrationCapability.Recommendations))
    }
    @Test fun explicitRecommendationCapabilityIsHonored() {
        assertTrue(IntegrationRoutingPolicy.allows(setOf(IntegrationCapability.Recommendations),
            IntegrationCapability.Recommendations))
        assertFalse(IntegrationRoutingPolicy.allows(emptySet(), IntegrationCapability.Recommendations))
    }
    @Test fun providerFailuresReturnFallback() = runBlocking {
        assertEquals("fallback", IntegrationRoutingPolicy.recover("fallback") { error("provider unavailable") })
        assertEquals("ok", IntegrationRoutingPolicy.recover("fallback") { "ok" })
    }
    @Test fun cancellationIsNotAnEmptyProviderResult() = runBlocking {
        var canceled = false
        try {
            IntegrationRoutingPolicy.recover("fallback") { throw CancellationException("user changed request") }
        } catch (_: CancellationException) { canceled = true }
        assertTrue(canceled)
    }
}
