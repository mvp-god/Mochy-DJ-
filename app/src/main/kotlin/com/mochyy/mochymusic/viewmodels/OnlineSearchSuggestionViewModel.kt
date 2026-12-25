// OnlineSearchSuggestionViewModel.kt

package com.mochyy.mochymusic.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.module.catalog.CatalogItem
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.module.catalog.filterExplicit
import com.mochyy.mochymusic.module.catalog.filterVideoSongs
import com.mochyy.mochymusic.module.catalog.MediaUrlParser
import com.mochyy.mochymusic.constants.OfflineModeKey
import com.mochyy.mochymusic.constants.PauseSearchHistoryKey
import com.mochyy.mochymusic.constants.HideExplicitKey
import com.mochyy.mochymusic.constants.HideVideoSongsKey
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.db.entities.SearchHistory
import com.mochyy.mochymusic.importer.ImportMatches
import com.mochyy.mochymusic.importer.ImportSource
import com.mochyy.mochymusic.importer.TrackMatcher
import com.mochyy.mochymusic.module.ExperimentalAudioSources
import com.mochyy.mochymusic.module.ServiceIds
import com.mochyy.mochymusic.utils.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OnlineSearchSuggestionViewModel
@Inject
constructor(
    @ApplicationContext val context: Context,
    database: MusicDatabase,
) : ViewModel() {
    val query = MutableStateFlow("")
    private val _viewState = MutableStateFlow(SearchSuggestionViewState())
    val viewState = _viewState.asStateFlow()

    private data class SearchPreferences(
        val paused: Boolean, val offline: Boolean, val hideExplicit: Boolean, val hideVideoSongs: Boolean,
    )

    init {
        viewModelScope.launch {
            val preferences = context.dataStore.data.map {
                SearchPreferences(
                    it[PauseSearchHistoryKey] ?: false, it[OfflineModeKey] ?: false,
                    it[HideExplicitKey] ?: false, it[HideVideoSongsKey] ?: false,
                )
            }.distinctUntilChanged()
            // Re-evaluate the route when the catalog, graph or provider account changes.
            val routeChanges = combine(
                com.mochyy.mochymusic.modules.graph.AppRoutes.plan,
                com.mochyy.mochymusic.backend.ServiceIntegrationBackend.stateVersion,
                CatalogBackend.isAvailable,
            ) { plan, version, available -> Triple(plan, version, available) }
            combine(query, preferences, routeChanges) { raw, prefs, _ -> raw.trim() to prefs }
                .flatMapLatest { (typed, prefs) ->
                    _viewState.value = SearchSuggestionViewState(query = typed, isLoading = typed.isNotEmpty())
                    val history = if (prefs.paused) flowOf(SmartSearchPolicy.history(emptyList(), typed, paused = true)) else
                        database.searchHistory().map { SmartSearchPolicy.history(it, typed) }
                    val local = if (typed.isEmpty()) flowOf(emptyList<CatalogItem>()) else
                        combine(
                            database.searchSongs(typed, OfflinePreviewSize),
                            database.searchAlbums(typed, OfflinePreviewSize),
                            database.searchArtists(typed, OfflinePreviewSize),
                            database.searchPlaylists(typed, OfflinePreviewSize),
                        ) { songs, albums, artists, playlists ->
                            com.mochyy.mochymusic.ui.screens.library.searchLibrary(
                                typed, if (prefs.hideVideoSongs) songs.filterNot { it.song.isVideo } else songs,
                                artists, albums, playlists,
                            ).filterExplicit(prefs.hideExplicit).filterVideoSongs(prefs.hideVideoSongs)
                        }
                    // Seed remote independently so Room results stream immediately even with a slow provider.
                    val online = SmartSearchPolicy.remoteFlow(
                        allowed = typed.isNotBlank() && !prefs.offline && hasRemoteSearchSource(),
                    ) { remoteState(typed, prefs) }
                    SmartSearchPolicy.mergeFlows(typed, history, local, online)
                }.collect { state ->
                    // flatMapLatest cancels old lookups; this additionally rejects a queued stale emission.
                    if (SmartSearchPolicy.isCurrent(state, query.value)) _viewState.value = state
                }
        }
    }

    private suspend fun remoteState(query: String, prefs: SearchPreferences): SearchSuggestionViewState {
        val hideExplicit = prefs.hideExplicit
        val hideVideoSongs = prefs.hideVideoSongs
        val activeService = ServiceHomeProvider.activeSearchModule()
        if (activeService != null) {
            // Active service module (Spotify, Apple Music, etc.) directly powers live search suggestions
            val experimental = ExperimentalAudioSources.isSource(activeService.serviceId)
            // Experimental providers do not guarantee explicit-content metadata.
            val hideUnverified = experimental && hideExplicit
            delay(180)
            val searchRes = withContext(Dispatchers.IO) {
                if (hideUnverified) null else activeService.search(query, limit = 8)
            }
            val queries = buildList {
                searchRes?.artists?.take(3)?.forEach { add(it.name) }
                searchRes?.tracks?.take(4)?.forEach { add("${it.title} ${it.artist}".trim()) }
                searchRes?.albums?.take(2)?.forEach { add(it.name) }
            }.distinct().take(6)

            val importSource = when (activeService.serviceId) {
                ServiceIds.SPOTIFY -> ImportSource.SPOTIFY
                ServiceIds.APPLE_MUSIC -> ImportSource.APPLE_MUSIC
                ServiceIds.NAVIDROME -> ImportSource.NAVIDROME
                else -> ImportSource.OTHER
            }
            val matcher = if (!experimental && CatalogBackend.isAvailable.value) {
                TrackMatcher(ImportMatches.get(context), importSource)
            } else null
            val matchedItems = withContext(Dispatchers.IO) {
                try {
                    searchRes?.tracks
                        ?.filter { !experimental || ExperimentalAudioSources.validTrackId(activeService.serviceId, it.id) }
                        ?.take(4)?.map { track ->
                        ServiceHomeProvider.toPlayableSongItem(track, activeService.serviceId, matcher)
                    }.orEmpty().distinctBy { it.id }.filterExplicit(hideExplicit).filterVideoSongs(hideVideoSongs)
                        .filter { SearchQuality.matchesAll(query, it.title, it.artists.map { artist -> artist.name }, partial = true) }
                } finally {
                    matcher?.flush()
                }
            }
            return SearchSuggestionViewState(suggestions = queries, items = matchedItems)
        }
        if (!CatalogBackend.isAvailable.value) return SearchSuggestionViewState()
        delay(120)
        val parsedUrl = MediaUrlParser.parse(query)
        val parsedItem = if (parsedUrl != null) fetchParsedUrlItem(parsedUrl) else null

        val result = if (parsedUrl != null) null else CatalogBackend.searchSuggestions(query).getOrNull()
        currentCoroutineContext().ensureActive()

        val rawItems = (listOfNotNull(parsedItem) +
            result
                ?.recommendedItems
                ?.distinctBy { it.id }
                ?.filter { it.id != parsedItem?.id }
                .orEmpty())
            .filterExplicit(hideExplicit)
            .filterVideoSongs(hideVideoSongs)

        val suggestedSongs = CatalogSearchQuality.suggestions(query, rawItems.filterIsInstance<SongItem>())
        // A large unrelated response is not evidence of a matching song.
        val extraSongMatches = if (parsedUrl == null && suggestedSongs.none { CatalogSearchQuality.strong(query, it) }) {
            withContext(Dispatchers.IO) {
                kotlinx.coroutines.withTimeoutOrNull(3000L) {
                    CatalogBackend.search(query, SearchFilter.FILTER_SONG).getOrNull()?.items
                        ?.filterIsInstance<SongItem>()
                        ?.filterExplicit(hideExplicit)
                        ?.filterVideoSongs(hideVideoSongs)
                        ?.let { CatalogSearchQuality.suggestions(query, it) }
                        ?.take(6)
                        .orEmpty()
                }.orEmpty()
            }
        } else {
            emptyList()
        }

        val allMatchedSongs = CatalogSearchQuality.suggestions(query, suggestedSongs + extraSongMatches)
        val topMatches = allMatchedSongs.filter { CatalogSearchQuality.credible(query, it) }.take(3)
        // Keep additional matches for this query, not generic Home recommendations.
        val recSongs = (allMatchedSongs + rawItems.filterIsInstance<SongItem>())
            .distinctBy { it.id }.filter { candidate ->
                topMatches.none { it.id == candidate.id } &&
                    SearchQuality.musicEligible(candidate.title, query, candidate.isVideoSong)
            }.take(4)
        val nonSongItems = if (parsedUrl != null) rawItems else rawItems.filter {
            it !is SongItem && SearchQuality.matchesAll(query, it.title, partial = true)
        }
        return SearchSuggestionViewState(
            suggestions = result?.queries.orEmpty(), topMatches = topMatches,
            recommendedSongs = recSongs, items = nonSongItems,
            isFromLink = parsedUrl != null,
        )
    }

    private suspend fun fetchParsedUrlItem(parsedUrl: MediaUrlParser.ParsedUrl): CatalogItem? {
        return try {
            when (parsedUrl) {
                is MediaUrlParser.ParsedUrl.Track -> CatalogBackend.queue(listOf(parsedUrl.id)).getOrNull()?.firstOrNull()
                is MediaUrlParser.ParsedUrl.Artist -> CatalogBackend.artist(parsedUrl.id).getOrNull()?.artist
                is MediaUrlParser.ParsedUrl.Album -> CatalogBackend.album(parsedUrl.id, withSongs = false).getOrNull()?.album
                is MediaUrlParser.ParsedUrl.Playlist -> CatalogBackend.playlist(parsedUrl.id).getOrNull()?.playlist
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

data class SearchSuggestionViewState(
    val history: List<SearchHistory> = emptyList(),
    val query: String = "",
    val localItems: List<CatalogItem> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val topMatches: List<SongItem> = emptyList(),
    val recommendedSongs: List<SongItem> = emptyList(),
    val items: List<CatalogItem> = emptyList(),
    val isFromLink: Boolean = false,
    val isLoading: Boolean = false,
)

internal fun hasRemoteSearchSource(): Boolean =
    com.mochyy.mochymusic.modules.graph.AppRoutes.searchSources().any {
        it != com.mochyy.mochymusic.modules.graph.SlotItems.Local
    }

/** Deterministic, query-scoped merge; local IDs win so library playback stays local. */
internal object SmartSearchPolicy {
    const val HistoryLimit = 10
    private fun key(text: String) = text.trim().lowercase(Locale.ROOT)

    fun history(rows: List<SearchHistory>, query: String, paused: Boolean = false): List<SearchHistory> =
        if (paused) emptyList() else rows.asSequence().filter { it.query.isNotBlank() && it.query.contains(query.trim(), ignoreCase = true) }
            .distinctBy { key(it.query) }.take(HistoryLimit).toList()

    fun isCurrent(state: SearchSuggestionViewState, typed: String): Boolean = state.query == typed.trim()

    fun remoteFlow(allowed: Boolean, lookup: suspend () -> SearchSuggestionViewState): Flow<SearchSuggestionViewState> =
        if (!allowed) flowOf(SearchSuggestionViewState()) else flow {
            val state = try {
                withTimeoutOrNull(8_000L) { lookup() } ?: SearchSuggestionViewState()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SearchSuggestionViewState()
            }
            currentCoroutineContext().ensureActive()
            emit(state)
        }.onStart { emit(SearchSuggestionViewState(isLoading = true)) }

    fun mergeFlows(
        query: String, history: Flow<List<SearchHistory>>, library: Flow<List<CatalogItem>>,
        remote: Flow<SearchSuggestionViewState>,
    ): Flow<SearchSuggestionViewState> =
        combine(history.onStart { emit(emptyList()) }, library.onStart { emit(emptyList()) }, remote) { recent, local, online ->
            merge(query, recent, local, online)
        }

    fun merge(
        query: String, history: List<SearchHistory>, library: List<CatalogItem>, remote: SearchSuggestionViewState,
    ): SearchSuggestionViewState {
        val seen = HashSet<String>()
        val local = library.filter { seen.add(it.id) }
        val top = remote.topMatches.filter { seen.add(it.id) }
        val more = remote.recommendedSongs.filter { seen.add(it.id) }
        val items = remote.items.filter { seen.add(it.id) }
        val historyKeys = history.mapTo(HashSet()) { key(it.query) }
        val suggestions = remote.suggestions.filter {
            it.isNotBlank() && key(it) !in historyKeys && SearchQuality.matchesAll(query, it, partial = true)
        }.distinctBy(::key)
        return remote.copy(query = query, history = history, localItems = local, topMatches = top,
            recommendedSongs = more, items = items, suggestions = suggestions)
    }
}

/** how many of each kind library search previews */
private const val OfflinePreviewSize = 8
