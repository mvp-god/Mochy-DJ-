package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.module.IntegrationTrack
import com.mochyy.mochymusic.module.ExperimentalAudioSources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException

/** Federate only explicitly configured catalog sources. No new package execution. */
internal object ProviderSearchPolicy {
    fun artists(credit: String): List<String> =
        (listOf(credit) + credit.split(Regex("(?i)\\s*(?:,|;|\\s&\\s|\\sfeat\\.?\\s|\\sft\\.?\\s|\\sfeaturing\\s|\\swith\\s)\\s*")))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun accepts(query: String, track: IntegrationTrack): Boolean =
        SearchQuality.words(query).isNotEmpty() && !SearchQuality.alternate(track.title, query) &&
            (SearchQuality.words(query) == SearchQuality.words(track.title) ||
                SearchQuality.exactPair(query, track.title, artists(track.artist)) ||
                MornyeSearchPolicy.repair(query, track.title, artists(track.artist)) != null)

    fun rank(query: String, rows: List<Pair<String, IntegrationTrack>>): List<Pair<String, IntegrationTrack>> =
        rows.filter { accepts(query, it.second) }
            .distinctBy { (id, track) -> id to (track.id ?: (track.title + "|" + track.artist)) }
            .sortedByDescending { (_, track) -> SearchQuality.score(query, track.title, artists(track.artist), false, false) }
            .take(12)

    suspend fun search(
        query: String,
        sources: List<String>,
        timeoutMs: Long = 2200L,
        fetch: suspend (String, String) -> List<IntegrationTrack>,
    ): List<Pair<String, IntegrationTrack>> = supervisorScope {
        val rows = sources.distinct().take(2).map { source ->
            async {
                val result = try {
                    withTimeoutOrNull(timeoutMs) { fetch(source,query) }.orEmpty()
                } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                result.take(20).map { source to it }
            }
        }.awaitAll().flatten()
        rank(query,rows)
    }

    fun directPersonalLibrary(source: String, id: String?, configured: Boolean, signedIn: Boolean): Boolean =
        configured && signedIn && ((source == "navidrome" && !id.isNullOrBlank() && id.length <= 250) ||
            ExperimentalAudioSources.validTrackId(source, id))
}
