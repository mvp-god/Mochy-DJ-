package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.db.entities.SearchHistory
import com.mochyy.mochymusic.module.catalog.SongItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SmartSearchPolicyTest {
    private fun song(id: String) = SongItem(id = id, title = "Track $id", artists = emptyList(), thumbnail = "")

    @Test fun tenRecentUniqueEntriesPreserveNewestSpelling() {
        val rows = listOf(SearchHistory(30, "Luz"), SearchHistory(29, " luz ")) +
            (28L downTo 10L).map { SearchHistory(it, "Song $it") }
        val history = SmartSearchPolicy.history(rows, "")
        assertEquals(10, history.size)
        assertEquals("Luz", history.first().query)
        assertFalse(history.any { it.id == 29L })
    }

    @Test fun partialHistoryAndPausePrivacy() {
        val rows = listOf(SearchHistory(3, "La Luna"), SearchHistory(2, "LUCES"), SearchHistory(1, "Sol"))
        assertEquals(listOf("La Luna", "LUCES"), SmartSearchPolicy.history(rows, "lu").map { it.query })
        assertTrue(SmartSearchPolicy.history(rows, "lu", paused = true).isEmpty())
    }

    @Test fun localResultsWinAndSuggestionsAreDeduplicated() {
        val local = song("local")
        val other = song("online")
        val recent = listOf(SearchHistory(1, "Luna"))
        val state = SmartSearchPolicy.merge("lu", recent, listOf(local, local), SearchSuggestionViewState(
            suggestions = listOf("LUNA", "Luz", " luz "), topMatches = listOf(local, other),
            recommendedSongs = listOf(other), items = listOf(local, other),
        ))
        assertEquals(listOf(local), state.localItems)
        assertEquals(listOf(other), state.topMatches)
        assertTrue(state.recommendedSongs.isEmpty())
        assertTrue(state.items.isEmpty())
        assertEquals(listOf("Luz"), state.suggestions)
    }

    @Test fun localAndHistoryAppearWhileRemoteWaits() = runBlocking {
        val local = song("local")
        val recent = SearchHistory(1, "Luz")
        val remote = SmartSearchPolicy.remoteFlow(true) { awaitCancellation() }
        val state = withTimeout(2_000) {
            SmartSearchPolicy.mergeFlows("lu", flowOf(listOf(recent)), flowOf(listOf(local)), remote)
                .first { it.localItems.isNotEmpty() && it.history.isNotEmpty() }
        }
        assertTrue(state.isLoading)
        assertEquals(listOf(local), state.localItems)
        assertEquals(listOf(recent), state.history)
    }

    @Test fun failureRetainsLibraryAndOfflineNeverCallsProvider() = runBlocking {
        val local = song("local")
        val failure = SmartSearchPolicy.remoteFlow(true) { throw IllegalStateException("provider") }
        val state = withTimeout(2_000) {
            SmartSearchPolicy.mergeFlows("lu", flowOf(emptyList()), flowOf(listOf(local)), failure)
                .first { !it.isLoading && it.localItems.isNotEmpty() }
        }
        assertEquals(listOf(local), state.localItems)
        var called = false
        val offline = SmartSearchPolicy.remoteFlow(false) { called = true; SearchSuggestionViewState() }.first()
        assertFalse(called)
        assertFalse(offline.isLoading)
    }

    @Test fun newQueryCancelsObsoleteRemoteAndRejectsStaleEmission() = runBlocking {
        val query = MutableStateFlow("lu")
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val fresh = CompletableDeferred<SearchSuggestionViewState>()
        val job = launch {
            query.flatMapLatest { typed ->
                SmartSearchPolicy.remoteFlow(true) {
                    if (typed == "lu") {
                        entered.complete(Unit)
                        try { awaitCancellation() } finally { cancelled.complete(Unit) }
                    } else SearchSuggestionViewState(query = typed)
                }
            }.collect { if (it.query == "luz") fresh.complete(it) }
        }
        try {
            withTimeout(2_000) {
                entered.await()
                query.value = "luz"
                cancelled.await()
                assertTrue(SmartSearchPolicy.isCurrent(fresh.await(), " luz "))
                assertFalse(SmartSearchPolicy.isCurrent(SearchSuggestionViewState(query = "lu"), "luz"))
            }
        } finally {
            job.cancel()
        }
    }
}
