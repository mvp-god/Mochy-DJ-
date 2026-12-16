// host gateway for separate .mochypck and built-in ServiceIntegrationModule instances (Spotify, Apple Music, etc.)

package com.mochyy.mochymusic.backend

import com.mochyy.mochymusic.module.AccountState
import com.mochyy.mochymusic.module.IntegrationCapability
import com.mochyy.mochymusic.module.IntegrationCategory
import com.mochyy.mochymusic.module.IntegrationSearchResult
import com.mochyy.mochymusic.module.IntegrationShelf
import com.mochyy.mochymusic.module.IntegrationTopStats
import com.mochyy.mochymusic.module.IntegrationTrack
import com.mochyy.mochymusic.module.ResolvedLinkResult
import com.mochyy.mochymusic.module.ServiceIntegrationModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** Keep provider capabilities separate; a playlist importer is not a recommendation engine. */
internal object IntegrationRoutingPolicy {
    fun allows(capabilities: Set<IntegrationCapability>, required: IntegrationCapability): Boolean = required in capabilities

    suspend fun <T> recover(fallback: T, operation: suspend () -> T): T = try {
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    }
}

/** tracks loaded ServiceIntegrationModule instances and routes search, recommendations, link matching & memory trimming */
object ServiceIntegrationBackend {

    private val byId = ConcurrentHashMap<String, ServiceIntegrationModule>()

    private val _modules = MutableStateFlow<List<ServiceIntegrationModule>>(emptyList())
    val modules: StateFlow<List<ServiceIntegrationModule>> = _modules.asStateFlow()

    /** monotonically incremented whenever packs load or a service signs in/out, so Home & Search react live */
    private val _stateVersion = MutableStateFlow(0)
    val stateVersion: StateFlow<Int> = _stateVersion.asStateFlow()

    fun setModules(list: List<ServiceIntegrationModule>) {
        byId.clear()
        list.forEach { byId[it.serviceId] = it }
        _modules.value = list
        _stateVersion.value++
    }

    fun notifyAccountChanged() {
        _stateVersion.value++
    }

    fun module(serviceId: String): ServiceIntegrationModule? = byId[serviceId]

    fun all(): List<ServiceIntegrationModule> = _modules.value

    fun isInstalled(serviceId: String): Boolean = byId.containsKey(serviceId)

    fun isSignedIn(serviceId: String): Boolean =
        byId[serviceId]?.accountState() is AccountState.SignedIn

    suspend fun resolveLink(serviceId: String, url: String): ResolvedLinkResult? {
        val module = byId[serviceId] ?: return null
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.LinkResolve)) return null
        return IntegrationRoutingPolicy.recover<ResolvedLinkResult?>(null) { module.resolveLink(url) }
    }

    suspend fun search(serviceId: String, query: String, limit: Int = 20): IntegrationSearchResult {
        val module = byId[serviceId] ?: return IntegrationSearchResult()
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.Search)) return IntegrationSearchResult()
        return IntegrationRoutingPolicy.recover(IntegrationSearchResult()) { module.search(query, limit) }
    }

    suspend fun personalizedShelves(serviceId: String): List<IntegrationShelf> {
        val module = byId[serviceId] ?: return emptyList()
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.MadeForYou)) return emptyList()
        return IntegrationRoutingPolicy.recover(emptyList<IntegrationShelf>()) { module.personalizedShelves() }
    }

    suspend fun categories(serviceId: String): List<IntegrationCategory> {
        val module = byId[serviceId] ?: return emptyList()
        return IntegrationRoutingPolicy.recover(emptyList<IntegrationCategory>()) { module.categories() }
    }

    suspend fun recommendations(
        serviceId: String,
        seedTracks: List<String> = emptyList(),
        seedArtists: List<String> = emptyList(),
        limit: Int = 25,
    ): List<IntegrationTrack> {
        val module = byId[serviceId] ?: return emptyList()
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.Recommendations)) return emptyList()
        return IntegrationRoutingPolicy.recover(emptyList<IntegrationTrack>()) { module.recommendations(seedTracks, seedArtists, limit) }
    }

    suspend fun topStats(serviceId: String, timeRange: String = "short_term", limit: Int = 25): IntegrationTopStats {
        val module = byId[serviceId] ?: return IntegrationTopStats(timeRange)
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.TopStats)) return IntegrationTopStats(timeRange)
        return IntegrationRoutingPolicy.recover(IntegrationTopStats(timeRange)) { module.topStats(timeRange, limit) }
    }

    suspend fun matchTrackLink(
        serviceId: String,
        title: String,
        artists: List<String>,
        album: String? = null,
        durationMs: Long? = null,
        isrc: String? = null,
    ): String? {
        val module = byId[serviceId] ?: return null
        if (!IntegrationRoutingPolicy.allows(module.integrationCapabilities, IntegrationCapability.LinkCopy)) return null
        return IntegrationRoutingPolicy.recover<String?>(null) { module.matchTrackLink(title, artists, album, durationMs, isrc) }
    }

    fun trimMemory() {
        _modules.value.forEach { runCatching { it.trimMemory() } }
        ServiceLinkResolver.trimMemory()
    }
}
