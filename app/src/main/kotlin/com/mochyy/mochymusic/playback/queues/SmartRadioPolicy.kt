package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.catalog.RadioGenrePolicy

/** Rank only candidates the anchored native radio actually returned. Popularity is
 * corroboration, not a second candidate source or a genre classification. */
internal object SmartRadioPolicy {
    const val MAX_ANCHOR_RESTARTS = 2
    const val MEMORY_LIMIT = 80
    const val ANCHOR_LIMIT = 32
    data class Candidate(val id: String, val year: Int? = null, val familiar: Boolean = false,
                         val genres: Set<RadioGenrePolicy.Family> = emptySet())
    fun <T> rank(rows: List<T>, anchorId: String, popular: Set<String>,
                 exposed: Set<String>, recent: Set<String>, anchorYear: Int?,
                 anchorGenres: Set<RadioGenrePolicy.Family> = emptySet(),
                 candidate: (T) -> Candidate): List<T> {
        val seen = hashSetOf(anchorId)
        return rows.filter { row ->
            val c = candidate(row)
            seen.add(c.id) && RadioGenrePolicy.affinity(anchorGenres,c.genres) != RadioGenrePolicy.Affinity.INCOMPATIBLE
        }.withIndex().sortedWith(
            compareByDescending<IndexedValue<T>> {
                RadioGenrePolicy.affinity(anchorGenres,candidate(it.value).genres) == RadioGenrePolicy.Affinity.COMPATIBLE
            }.thenByDescending { indexed ->
                val c = candidate(indexed.value)
                // Prefer corroborated hits, but keep exposure penalties and genre-compatible/unknown native rows.
                val hit = if (c.id in popular) 7 else 0
                val familiarity = if (c.familiar) 2 else 0
                val era = if (anchorYear != null && c.year != null &&
                    kotlin.math.abs(anchorYear.toLong() - c.year) <= 5) 1 else 0
                // Bounded native order bonus. Repetition is a soft penalty, never a permanent rejection.
                hit + familiarity + era + (if (indexed.index < 5) 1 else 0) -
                    (if (c.id in exposed) 2 else 0) - (if (c.id in recent) 2 else 0)
            }.thenBy { it.index }
        ).map { it.value }
    }
    fun remember(previous: List<String>, shown: List<String>): List<String> =
        (shown + previous).distinct().take(MEMORY_LIMIT)

    fun canRestart(attempts: Int, originalProvider: String?, currentProvider: String?): Boolean =
        attempts < MAX_ANCHOR_RESTARTS && originalProvider != null && originalProvider == currentProvider

    fun <T> fresh(rows: List<T>, queued: Set<String>, id: (T) -> String): List<T> {
        val seen = queued.toMutableSet()
        return rows.filter { seen.add(id(it)) }
    }
}
