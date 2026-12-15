package com.mochyy.mochymusic.catalog

import com.mochyy.mochymusic.viewmodels.SearchQuality

/** Pure query policy: only unique, plausible canonical hints; never invent playback IDs. */
internal object CatalogHintPolicy {
    data class Row(val title: String, val artist: String)
    data class Split(val title: String, val artist: String)
    fun splits(query: String): List<Split> {
        val tokens = SearchQuality.words(query)
        if (tokens.size !in 2..10) return emptyList()
        return (1 until tokens.size).flatMap { n ->
            listOf(Split(tokens.take(n).joinToString(" "), tokens.drop(n).joinToString(" ")),
                   Split(tokens.drop(n).joinToString(" "), tokens.take(n).joinToString(" ")))
        }.distinct()
    }
    fun choose(query: String, rows: List<Row>): String? {
        val hints = rows.asSequence().mapNotNull { row ->
            SearchQuality.canonicalHint(query, row.title, listOf(row.artist)) ?:
                SearchQuality.recoveryQuery(query, row.title, listOf(row.artist))
        }.distinct().take(2).toList()
        return hints.singleOrNull()
    }
}
