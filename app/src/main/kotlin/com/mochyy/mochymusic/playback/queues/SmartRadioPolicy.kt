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
    data class ArtistIdentity(val id: String?, val name: String)

    private fun sameArtist(a: ArtistIdentity, b: ArtistIdentity): Boolean =
        if (!a.id.isNullOrBlank() && !b.id.isNullOrBlank()) a.id == b.id
        else a.name.isNotBlank() && a.name.trim().equals(b.name.trim(), ignoreCase = true)

    /** Keep native ranking within each group, cap repeated anchor artists if enough alternatives
     * exist, and keep a small runway if this provider page lacks alternatives. Unknown artists
     * are never classified as the anchor by guess. Does not add new recommendations. */
    fun <T> diversify(rows: List<T>, anchor: List<ArtistIdentity>, artists: (T) -> List<ArtistIdentity>): List<T> {
        if (anchor.isEmpty() || rows.size < 2) return rows
        val (same, other) = rows.partition { row ->
            artists(row).any { candidate -> anchor.any { sameArtist(it, candidate) } }
        }
        if (same.isEmpty() || other.isEmpty()) return rows
        // 17 related tracks + 3 anchor tracks = 85/15. A sparse page can retain more
        // (up to a minimum eight-track runway) without fetching arbitrary padding.
        val targetSame = other.size * 15 / 85
        val sameCount = maxOf(targetSame, minOf(rows.size, 8) - other.size).coerceIn(0, same.size)
        if (sameCount == 0) return other
        val total = other.size + sameCount
        return buildList {
            var sameIndex = 0
            var otherIndex = 0
            repeat(total) { index ->
                if (sameIndex < sameCount && (otherIndex == other.size ||
                        (index + 1) * sameCount / total > sameIndex)) add(same[sameIndex++])
                else add(other[otherIndex++])
            }
        }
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
