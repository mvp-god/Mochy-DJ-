// OnlineSearchViewModel.kt

package com.mochyy.mochymusic.viewmodels

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.backend.ServiceIntegrationBackend
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.catalog.LocalMetadataCatalog
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SearchSummary
import kotlinx.coroutines.withTimeoutOrNull
import com.mochyy.mochymusic.constants.HideExplicitKey
import com.mochyy.mochymusic.constants.HideVideoSongsKey
import com.mochyy.mochymusic.constants.HideYoutubeShortsKey
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.importer.ImportMatches
import com.mochyy.mochymusic.importer.ImportSource
import com.mochyy.mochymusic.importer.TrackMatcher
import com.mochyy.mochymusic.models.ItemsPage
import com.mochyy.mochymusic.models.toMediaMetadata
import com.mochyy.mochymusic.module.IntegrationArtist
import com.mochyy.mochymusic.module.IntegrationSearchResult
import com.mochyy.mochymusic.module.IntegrationTrack
import com.mochyy.mochymusic.module.ServiceIds
import com.mochyy.mochymusic.module.ExperimentalAudioSources
import com.mochyy.mochymusic.module.catalog.SearchSummaryPage
import com.mochyy.mochymusic.module.catalog.filterExplicit
import com.mochyy.mochymusic.module.catalog.filterVideoSongs
import com.mochyy.mochymusic.module.catalog.filterYoutubeShorts
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.playback.queues.YouTubeQueue
import com.mochyy.mochymusic.ui.component.TopToaster
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import com.mochyy.mochymusic.utils.reportException
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.mochyy.mochymusic.modules.graph.AppRoutes
import com.mochyy.mochymusic.modules.graph.SlotItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class OnlineSearchViewModel
@Inject
constructor(
    @ApplicationContext val context: Context,
    savedStateHandle: SavedStateHandle,
    private val database: MusicDatabase,
) : ViewModel() {
    // navigation already decoded it, decoding again turned a typed + into a space
    val query = savedStateHandle.get<String>("query").orEmpty()
    val filter = MutableStateFlow<com.mochyy.mochymusic.module.catalog.SearchFilter?>(null)
    var summaryPage by mutableStateOf<SearchSummaryPage?>(null)
    var summaryFailed by mutableStateOf(false)
    var exactSongMatches by mutableStateOf<List<com.mochyy.mochymusic.module.catalog.SongItem>>(emptyList())
        private set
    val viewStateMap = mutableStateMapOf<String, ItemsPage?>()
    val failedFilters = mutableStateMapOf<String, Boolean>()

    /** non-null when an installed service module (Spotify, Apple Music, etc.) is replacing Mochy Search */
    var activeServiceId by mutableStateOf<String?>(null)
        private set
    var activeServiceName by mutableStateOf<String?>(null)
        private set
    // A match in a configured catalog is independently visible, even when the native
    // catalog cannot return the same recording. No invented playable IDs here.
    var externalCatalogMatches by mutableStateOf<List<Pair<String, IntegrationTrack>>>(emptyList())
        private set
    var serviceResult by mutableStateOf<IntegrationSearchResult?>(null)
        private set
    var serviceSearching by mutableStateOf(false)
        private set
    var serviceBusyTrackKey by mutableStateOf<String?>(null)
        private set

    /** every source search can switch between, from the app graph's search stack, the first one being where it opens */
    val sources: List<Pair<String, String>> = AppRoutes.searchSources().map { id -> id to sourceName(id) }

    var selectedSource by mutableStateOf(sources.firstOrNull()?.first ?: SlotItems.Catalog)
        private set

    private var searchJob: Job? = null

    init {
        start(selectedSource)
    }

    /** runs the same search on another source from the stack, the chips above the results */
    fun selectSource(id: String) {
        if (id == selectedSource) return
        selectedSource = id
        serviceResult = null
        externalCatalogMatches = emptyList()
        summaryPage = null
        summaryFailed = false
        failedFilters.clear()
        exactSongMatches = emptyList()
        viewStateMap.clear()
        start(id)
    }

    private fun sourceName(id: String): String =
        if (AppRoutes.isService(id)) ServiceIntegrationBackend.module(id)?.info?.name ?: id
        else CatalogBackend.activeProviderName.value ?: "YouTube Music"

    private fun start(source: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val activeMod = if (AppRoutes.isService(source)) ServiceIntegrationBackend.module(source) else null
            if (activeMod != null) {
                activeServiceId = activeMod.serviceId
                activeServiceName = activeMod.info.name
                serviceSearching = true
                val res = withContext(Dispatchers.IO) {
                    if (ExperimentalAudioSources.isSource(activeMod.serviceId) && context.dataStore.get(HideExplicitKey, false)) IntegrationSearchResult()
                    else runCatching { activeMod.search(query, limit = 25) }.getOrElse { IntegrationSearchResult() }
                }
                serviceResult = res
                serviceSearching = false
                return@launch
            }
            activeServiceId = null
            activeServiceName = null

            filter.collectLatest { activeFilter ->
                loadFilter(activeFilter)
            }
        }
    }

    fun retry() {
        if (activeServiceId != null) return
        val activeFilter = filter.value
        if (activeFilter == null) {
            summaryFailed = false
        } else {
            failedFilters[activeFilter.value] = false
        }
        viewModelScope.launch {
            loadFilter(activeFilter)
        }
    }

    // Use local library/history as metadata hints only, not synthetic playback IDs.
    private suspend fun localHint(): String? = withContext(Dispatchers.IO) {
        val tokens = SearchQuality.words(query)
        val prefixes = listOfNotNull(tokens.firstOrNull(), tokens.lastOrNull())
            .map { it.take(3) }.filter { it.length >= 2 }.distinct()
        val history = prefixes.flatMap { database.localCatalogHints(it) }.distinctBy { it.id }
        val hints = history.mapNotNull { song ->
            SearchQuality.canonicalHint(query, song.title, song.artists.map { it.name })
                ?: SearchQuality.recoveryQuery(query, song.title, song.artists.map { it.name })
                ?: MornyeSearchPolicy.repair(query, song.title, song.artists.map { it.name })
        }.distinct()
        hints.singleOrNull()
            ?: com.mochyy.mochymusic.catalog.UniversalRecordingMemory.get(context).hint(query)
            ?: LocalMetadataCatalog.hint(context, query)
    }

    private suspend fun localLyricHint(): String? = withContext(Dispatchers.IO) {
        val fragment = query.trim().lowercase(java.util.Locale.ROOT)
        if (fragment.length !in 16..160 || SearchQuality.words(fragment).size < 4) return@withContext null
        val song = database.localEmbeddedLyricMatches(fragment).singleOrNull() ?: return@withContext null
        (song.title + " " + song.artists.joinToString(" ") { it.name }).trim()
    }

    // Consult only the user's configured search services. Metadata hints are not playable
    // IDs; the native catalog still has to find and validate the actual recording.
    private suspend fun integrationHint(): String? = withContext(Dispatchers.IO) {
        if (com.mochyy.mochymusic.utils.OfflineMode.isOn ||
            com.mochyy.mochymusic.utils.DataSaver.isActive(context) ||
            !com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(context).metadataReserve ||
            !LocalMetadataCatalog.learningEnabled(context) ||
            context.dataStore.get(com.mochyy.mochymusic.constants.PauseListenHistoryKey, false) ||
            SearchQuality.words(query).size !in 2..10 || query.length > 180) return@withContext null
        val providers = AppRoutes.searchSources().filter { AppRoutes.isService(it) && ServiceIntegrationBackend.isSignedIn(it) && !ExperimentalAudioSources.isSource(it) }
        val matches = ProviderSearchPolicy.search(query, providers) { id, text ->
            ServiceIntegrationBackend.search(id,text,limit = 20).tracks
        }
        val hints = matches.mapNotNull { (_,track) ->
            val artists = ProviderSearchPolicy.artists(track.artist)
            SearchQuality.recoveryQuery(query,track.title,artists)
                ?: MornyeSearchPolicy.repair(query,track.title,artists)
        }
        withContext(Dispatchers.Main) {
            if (activeServiceId == null && !context.dataStore.get(HideExplicitKey,false))
                externalCatalogMatches = matches
        }
        return@withContext hints.distinct().singleOrNull()

    }

    private suspend fun recover(candidates: List<SongItem>, hideExplicit: Boolean, hideVideo: Boolean, hideShorts: Boolean): List<SongItem> {
        if (candidates.any { CatalogSearchQuality.strong(query, it) }) {
            // A title-only hit could be a different artist's recording. Keep the native
            // results and show independent configured catalog matches as well.
            if (!hideExplicit && candidates.none { CatalogSearchQuality.exactPair(query,it) })
                withTimeoutOrNull(2600L) { integrationHint() }
            return emptyList()
        }
        val local = withTimeoutOrNull(250L) {
            try { localHint()?.let { it to false } ?: localLyricHint()?.let { it to true } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        }
        val typo = candidates.take(40).mapNotNull {
            MornyeSearchPolicy.repair(query, it.title, it.artists.map { a -> a.name })
        }.distinct().singleOrNull()
        val external = if (!hideExplicit) withTimeoutOrNull(2600L) { integrationHint() } else null
        val canonical = local?.first ?: CatalogSearchQuality.recoveryQuery(query, candidates) ?: typo
            ?: external
            ?: SearchQuality.alternateNativeQuery(query)
        val matchQuery = local?.takeIf { it.second }?.first ?: typo?.takeIf { it == canonical } ?: query
        if (canonical == null || SearchQuality.words(canonical) == SearchQuality.words(query)) return emptyList()
        return withTimeoutOrNull(2200L) {
            CatalogBackend.search(canonical, SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty()
                .filterExplicit(hideExplicit).filterVideoSongs(hideVideo).filterYoutubeShorts(hideShorts)
                .filterIsInstance<SongItem>().filter {
                    SearchQuality.musicEligible(it.title, matchQuery, it.isVideoSong) && CatalogSearchQuality.credible(matchQuery, it)
                }
        }.orEmpty()
    }

    private suspend fun loadFilter(activeFilter: com.mochyy.mochymusic.module.catalog.SearchFilter?) {
        if (activeFilter == null) {
            if (summaryPage != null || summaryFailed) return
            CatalogBackend
                .searchSummary(query)
                .onSuccess { result ->
                    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                    val hideVideoSongs = context.dataStore.get(HideVideoSongsKey, false)
                    val hideYoutubeShorts = context.dataStore.get(HideYoutubeShortsKey, true)
                    summaryFailed = false
                    val page = result.filterExplicit(hideExplicit)
                        .filterVideoSongs(hideVideoSongs).filterYoutubeShorts(hideYoutubeShorts).withoutRepeats()
                    val songs = page.summaries.flatMap { it.items }
                        .filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>()
                    // Render the native summary before any optional recovery lookup.
                    exactSongMatches = CatalogSearchQuality.exactMatches(query, songs)
                    summaryPage = page
                    val extra = if (SearchQuality.words(query).size >= 2 && songs.none { CatalogSearchQuality.strong(query, it) }) {
                        withTimeoutOrNull(1600L) {
                            CatalogBackend.search(query, SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty()
                                .filterExplicit(hideExplicit).filterVideoSongs(hideVideoSongs).filterYoutubeShorts(hideYoutubeShorts)
                                .filterIsInstance<SongItem>()
                        }.orEmpty()
                    } else emptyList()
                    val recovered = recover(songs + extra, hideExplicit, hideVideoSongs, hideYoutubeShorts)
                    val candidates = (songs + extra + recovered).distinctBy { it.id }
                    exactSongMatches = CatalogSearchQuality.exactMatches(query, candidates)
                    val knownIds = page.summaries.flatMap { it.items }.mapTo(HashSet()) { it.id }
                    val additional = (CatalogSearchQuality.music(query, extra)
                        .filter { CatalogSearchQuality.credible(query, it) } + recovered)
                        .distinctBy { it.id }.filter { it.id !in knownIds }
                    if (additional.isNotEmpty()) {
                        summaryPage = page.copy(summaries = page.summaries + SearchSummary(
                            context.getString(com.mochyy.mochymusic.R.string.mochi_catalog_related), additional
                        ))
                    }
                }.onFailure {
                    summaryFailed = true
                    reportException(it)
                    if (!context.dataStore.get(HideExplicitKey, false))
                        withTimeoutOrNull(2600L) { integrationHint() }
                }
        } else {
            val key = activeFilter.value
            if (viewStateMap[key] != null || failedFilters[key] == true) return
            CatalogBackend
                .search(query, activeFilter)
                .onSuccess { result ->
                    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                    val hideVideoSongs = context.dataStore.get(HideVideoSongsKey, false)
                    val hideYoutubeShorts = context.dataStore.get(HideYoutubeShortsKey, true)
                    failedFilters[key] = false
                    val rows = result.items.distinctBy { it.id }
                        .filterExplicit(hideExplicit).filterVideoSongs(hideVideoSongs).filterYoutubeShorts(hideYoutubeShorts)
                    val ordered = if (activeFilter == com.mochyy.mochymusic.module.catalog.SearchFilter.FILTER_SONG) {
                        val summarySongs = summaryPage?.summaries.orEmpty().flatMap { it.items }
                            .filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>()
                        CatalogSearchQuality.music(query, rows.filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>() +
                            exactSongMatches + summarySongs)
                    } else rows
                    viewStateMap[key] = ItemsPage(ordered, result.continuation)
                    if (activeFilter == SearchFilter.FILTER_ALBUM && rows.isEmpty()) {
                        val hint = withTimeoutOrNull(150L) {
                            withContext(Dispatchers.IO) { LocalMetadataCatalog.albumHint(context, query) }
                        }
                        if (hint != null && SearchQuality.words(hint) != SearchQuality.words(query)) {
                            val recoveredAlbums = withTimeoutOrNull(2200L) {
                                CatalogBackend.search(hint, activeFilter).getOrNull()?.items.orEmpty()
                                    .filterExplicit(hideExplicit).filterVideoSongs(hideVideoSongs)
                                    .filterYoutubeShorts(hideYoutubeShorts)
                            }.orEmpty().filterIsInstance<com.mochyy.mochymusic.module.catalog.AlbumItem>()
                                .filter { SearchQuality.words(it.title) == SearchQuality.words(query) }
                            if (recoveredAlbums.isNotEmpty() && filter.value == activeFilter && activeServiceId == null &&
                                viewStateMap[key]?.continuation == result.continuation) {
                                viewStateMap[key] = ItemsPage(recoveredAlbums, result.continuation)
                            }
                        }
                    }
                    if (activeFilter == com.mochyy.mochymusic.module.catalog.SearchFilter.FILTER_SONG &&
                        ordered.filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>()
                            .none { CatalogSearchQuality.exactPair(query, it) && CatalogSearchQuality.strong(query,it) }) {
                        val candidates = rows.filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>() +
                            summaryPage?.summaries.orEmpty().flatMap { it.items }
                                .filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>()
                        val recovered = recover(candidates, hideExplicit, hideVideoSongs, hideYoutubeShorts)
                        if (recovered.isNotEmpty() && filter.value == activeFilter && activeServiceId == null &&
                            viewStateMap[key]?.continuation == result.continuation) {
                            viewStateMap[key] = ItemsPage(
                                (recovered + CatalogSearchQuality.music(query, ordered.filterIsInstance<SongItem>() + recovered)).distinctBy { it.id },
                                result.continuation,
                            )
                        }
                    }
                }.onFailure {
                    failedFilters[key] = true
                    reportException(it)
                    if (activeFilter == SearchFilter.FILTER_SONG && !context.dataStore.get(HideExplicitKey, false))
                        withTimeoutOrNull(2600L) { integrationHint() }
                }
        }
    }

    // youtube sometimes lists the same song twice in one section, and two rows with one key closed the app
    private fun SearchSummaryPage.withoutRepeats() =
        copy(summaries = summaries.map { section -> section.copy(items = section.items.distinctBy { it.id }) })

    fun loadMore() {
        if (activeServiceId != null) return
        val filter = filter.value?.value
        viewModelScope.launch {
            if (filter == null) return@launch
            val viewState = viewStateMap[filter] ?: return@launch
            val continuation = viewState.continuation
            if (continuation != null) {
                val searchResult =
                    CatalogBackend.searchContinuation(continuation).getOrNull() ?: return@launch
                val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                val hideVideoSongs = context.dataStore.get(HideVideoSongsKey, false)
                val hideYoutubeShorts = context.dataStore.get(HideYoutubeShortsKey, true)
                val newItems = searchResult.items
                    .filterExplicit(hideExplicit)
                    .filterVideoSongs(hideVideoSongs)
                    .filterYoutubeShorts(hideYoutubeShorts)
                // Never append an old page after a provider or filter switch.
                if (activeServiceId != null || this@OnlineSearchViewModel.filter.value?.value != filter ||
                    viewStateMap[filter]?.continuation != continuation) return@launch
                val combined = (viewState.items + newItems).distinctBy { it.id }
                val ordered = if (filter == com.mochyy.mochymusic.module.catalog.SearchFilter.FILTER_SONG.value)
                    CatalogSearchQuality.music(query, combined.filterIsInstance<com.mochyy.mochymusic.module.catalog.SongItem>())
                else combined
                viewStateMap[filter] = ItemsPage(ordered, searchResult.continuation?.takeIf { it != continuation })
            }
        }
    }

    fun canPlayExternalTrack(serviceId: String, track: IntegrationTrack): Boolean =
        ProviderSearchPolicy.directPersonalLibrary(serviceId,track.id,
            serviceId in AppRoutes.searchSources(),ServiceIntegrationBackend.isSignedIn(serviceId))

    fun openExternalTrack(serviceId: String, track: IntegrationTrack, playerConnection: PlayerConnection) {
        if (canPlayExternalTrack(serviceId,track)) playServiceTrackFrom(serviceId,track,playerConnection)
        else if (serviceId in AppRoutes.searchSources()) selectSource(serviceId)
    }

    fun playServiceTrack(track: IntegrationTrack, playerConnection: PlayerConnection) {
        val serviceId = activeServiceId ?: return
        playServiceTrackFrom(serviceId,track,playerConnection)
    }

    private fun playServiceTrackFrom(serviceId: String, track: IntegrationTrack, playerConnection: PlayerConnection) {
        if (serviceId !in AppRoutes.searchSources() || !ServiceIntegrationBackend.isSignedIn(serviceId)) return
        if (serviceId == ServiceIds.NAVIDROME && track.id.isNullOrBlank()) return
        if (ExperimentalAudioSources.isSource(serviceId) &&
            (!ExperimentalAudioSources.validTrackId(serviceId, track.id) || context.dataStore.get(HideExplicitKey, false))) return
        val importSource = importSourceOf(serviceId)
        val key = trackKey(track)
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { serviceBusyTrackKey = key }
            try {
                val matcher = if (serviceId != ServiceIds.NAVIDROME && !ExperimentalAudioSources.isSource(serviceId) && CatalogBackend.isAvailable.value)
                    TrackMatcher(ImportMatches.get(context), importSource) else null
                val songItem = try {
                    ServiceHomeProvider.toPlayableSongItem(track, serviceId, matcher)
                } finally {
                    matcher?.flush()
                }
                withContext(Dispatchers.Main) {
                    if (CatalogBackend.isAvailable.value && !songItem.id.startsWith("svc:")) {
                        playerConnection.playQueue(YouTubeQueue.radio(songItem.toMediaMetadata()))
                    } else {
                        playerConnection.playQueue(
                            ListQueue(title = track.title, items = listOf(songItem.toMediaItem()),
                                restrictAutoplay = ExperimentalAudioSources.isSource(serviceId)),
                        )
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (serviceBusyTrackKey == key) serviceBusyTrackKey = null
                }
            }
        }
    }

    fun startServiceRadio(seed: IntegrationTrack, playerConnection: PlayerConnection) {
        val serviceId = activeServiceId ?: return
        val serviceName = activeServiceName ?: serviceId
        if (ExperimentalAudioSources.isSource(serviceId)) return
        val importSource = importSourceOf(serviceId)
        val key = trackKey(seed)
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { serviceBusyTrackKey = key }
            try {
                val recs = ServiceIntegrationBackend.recommendations(
                    serviceId = serviceId,
                    seedTracks = listOfNotNull(seed.id),
                    limit = 16,
                )
                val candidates = (listOf(seed) + recs).distinctBy { it.id ?: "${it.title}|${it.artist}" }
                val matcher = if (CatalogBackend.isAvailable.value) TrackMatcher(ImportMatches.get(context), importSource) else null
                val gate = Semaphore(4)
                val items = try {
                    coroutineScope {
                        candidates.take(15).map { t ->
                            async { gate.withPermit { ServiceHomeProvider.toPlayableSongItem(t, serviceId, matcher) } }
                        }.awaitAll().distinctBy { it.id }
                    }
                } finally {
                    matcher?.flush()
                }
                if (items.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playerConnection.playQueue(
                            ListQueue(
                                title = "${seed.title} Radio",
                                items = items.map { it.toMediaItem() },
                            ),
                        )
                    }
                    TopToaster.show("Started $serviceName Radio (${items.size} tracks)", thumbnail = seed.artworkUrl)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (serviceBusyTrackKey == key) serviceBusyTrackKey = null
                }
            }
        }
    }

    fun startArtistRadio(artist: IntegrationArtist, playerConnection: PlayerConnection) {
        val serviceId = activeServiceId ?: return
        val serviceName = activeServiceName ?: serviceId
        if (ExperimentalAudioSources.isSource(serviceId)) return
        val importSource = importSourceOf(serviceId)
        val key = "artist:${artist.id}"
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { serviceBusyTrackKey = key }
            try {
                val recs = ServiceIntegrationBackend.recommendations(
                    serviceId = serviceId,
                    seedArtists = listOf(artist.id),
                    limit = 16,
                )
                val matcher = if (CatalogBackend.isAvailable.value) TrackMatcher(ImportMatches.get(context), importSource) else null
                val gate = Semaphore(4)
                val items = try {
                    coroutineScope {
                        recs.take(15).map { t ->
                            async { gate.withPermit { ServiceHomeProvider.toPlayableSongItem(t, serviceId, matcher) } }
                        }.awaitAll().distinctBy { it.id }
                    }
                } finally {
                    matcher?.flush()
                }
                if (items.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playerConnection.playQueue(
                            ListQueue(
                                title = "${artist.name} Radio",
                                items = items.map { it.toMediaItem() },
                            ),
                        )
                    }
                    TopToaster.show("Started ${artist.name} Radio ($serviceName)", thumbnail = artist.artworkUrl)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (serviceBusyTrackKey == key) serviceBusyTrackKey = null
                }
            }
        }
    }

    fun trackKey(track: IntegrationTrack): String = "${track.id ?: track.title}|${track.artist}"

    private fun importSourceOf(serviceId: String): ImportSource = when (serviceId) {
        ServiceIds.SPOTIFY -> ImportSource.SPOTIFY
        ServiceIds.APPLE_MUSIC -> ImportSource.APPLE_MUSIC
        ServiceIds.NAVIDROME -> ImportSource.NAVIDROME
        else -> ImportSource.OTHER
    }
}
