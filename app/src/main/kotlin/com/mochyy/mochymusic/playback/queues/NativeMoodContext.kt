package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.catalog.MusicIdentity

/** Evidence, not a genre classifier: prefer native related IDs/credits and seed artists. */
object NativeMoodContext {
    data class Track(val id: String, val artists: List<String>)
    data class Evidence(val seedArtists: Set<String>, val relatedIds: Set<String>, val relatedArtists: Set<String>)

    fun evidence(seedArtists: List<String>, related: List<Track>): Evidence = Evidence(
        seedArtists.map(MusicIdentity::key).filter { it.isNotBlank() }.toSet(),
        related.map { it.id }.toSet(),
        related.flatMap { it.artists }.map(MusicIdentity::key).filter { it.isNotBlank() }.toSet()
    )

    fun popular(title: String): Boolean = MusicIdentity.key(title) in setOf("populares", "popular", "popular music", "popular songs")

    fun runwaySize(title: String?, default: Int, extraPrefetch: Boolean = true): Int =
        if (extraPrefetch && title != null && popular(title)) maxOf(default, 20) else default

    /** Only provider-native pages are permitted for a selected category. */
    fun <T> freshPage(rows: List<T>, queued: Set<String>, id: (T) -> String): List<T> {
        val seen = queued.toMutableSet()
        return rows.filter { seen.add(id(it)) }
    }
    fun nextContinuation(current: String, next: String?, seen: MutableSet<String>): String? {
        seen.add(current)
        return next?.takeIf { it.isNotBlank() && it !in seen }
    }

    fun selectedForSeed(activeSeed: String?, currentSeed: String?, activeProvider: String?, provider: String?): Boolean =
        activeSeed != null && activeSeed == currentSeed && activeProvider != null && activeProvider == provider

    fun <T> order(rows: List<T>, evidence: Evidence, track: (T) -> Track): List<T> =
        rows.sortedByDescending { item ->
            val row = track(item)
            val credits = row.artists.map(MusicIdentity::key).toSet()
            when {
                row.id in evidence.relatedIds -> 3
                credits.any { it in evidence.seedArtists } -> 2
                credits.any { it in evidence.relatedArtists } -> 1
                else -> 0
            }
        }
}
