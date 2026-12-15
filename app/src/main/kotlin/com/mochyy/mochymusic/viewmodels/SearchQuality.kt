package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.playback.queues.StudioEditionPolicy
import java.text.Normalizer
import java.util.Locale

/** Search relevance only; does not change radio, catalog endpoints, or the selected recording. */
internal object SearchQuality {
    private val marks = Regex("\\p{M}+")
    private val breaks = Regex("[^\\p{L}\\p{N}]+")
    private val alternateMarkers = listOf("nightcore", "slowed", "sped up", "karaoke", "cover", "tribute", "tributo", "remix", "en vivo", "en directo", "live at", "live version", "instrumental")
    fun words(text: String): List<String> =
        marks.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
            .split(breaks).filter { it.isNotBlank() }

    private fun containsPhrase(tokens: List<String>, phrase: List<String>): Boolean =
        phrase.isNotEmpty() && tokens.windowed(phrase.size).any { it == phrase }

    fun alternate(title: String, query: String): Boolean {
        val titleWords = words(title)
        val queryWords = words(query)
        return alternateMarkers.any { marker ->
            val tokens = words(marker)
            containsPhrase(titleWords, tokens) && !containsPhrase(queryWords, tokens)
        }
    }

    private fun matches(word: String, candidate: String, prefix: Boolean): Boolean =
        word == candidate || (prefix && candidate.startsWith(word))

    fun matchesAll(query: String, title: String, artists: List<String> = emptyList(), partial: Boolean = false): Boolean {
        val typed = words(query)
        val available = words(title) + artists.flatMap(::words)
        return typed.isNotEmpty() && typed.withIndex().all { (index, word) ->
            available.any { matches(word, it, partial && index == typed.lastIndex) }
        }
    }

    fun creditHits(query: String, artists: List<String>): Int {
        val credits = artists.flatMap(::words).toSet()
        return words(query).distinct().count { it in credits }
    }

    fun score(query: String, title: String, artists: List<String>, audio: Boolean, video: Boolean, album: Boolean = false): Int {
        val typed = words(query).distinct()
        if (typed.isEmpty()) return 0
        val titleWords = words(title)
        val credits = artists.flatMap(::words)
        val hits = typed.count { it in titleWords || it in credits }
        if (hits == 0) return 0
        val complete = hits == typed.size
        // Coverage first. A real credit outranks an artist name pasted into a video title.
        return (hits * 1000 / typed.size + (if (complete) 1000 else 0) +
            creditHits(query, artists) * 120 + (if (audio) 260 else 0) +
            (if (album) 35 else 0) + (if (titleWords == words(query)) 75 else 0) -
            (if (video) 200 else 0) - (if (alternate(title, query)) 400 else 0)).coerceAtLeast(1)
    }

    fun strong(query: String, title: String, artists: List<String>, audio: Boolean): Boolean =
        audio && matchesAll(query, title, artists) && !alternate(title, query) &&
            (creditHits(query, artists) > 0 || words(title) == words(query))

    fun musicEligible(title: String, query: String, video: Boolean): Boolean =
        !video && !StudioEditionPolicy.videoMarker(title) && !alternate(title, query)
}

internal object CatalogSearchQuality {
    fun verified(song: SongItem): Boolean = StudioEditionPolicy.verifiedAudio(song.musicVideoType, song.title)
    fun strong(query: String, song: SongItem): Boolean =
        SearchQuality.strong(query, song.title, song.artists.map { it.name }, verified(song))
    fun score(query: String, song: SongItem): Int = SearchQuality.score(
        query, song.title, song.artists.map { it.name }, verified(song),
        song.isVideoSong || StudioEditionPolicy.videoMarker(song.title), song.album != null
    )
    fun matches(query: String, song: SongItem, partial: Boolean = false): Boolean =
        SearchQuality.matchesAll(query, song.title, song.artists.map { it.name }, partial)
    fun rank(query: String, songs: List<SongItem>): List<SongItem> =
        songs.distinctBy { it.id }.sortedByDescending { score(query, it) }

    /** Exact matches outrank broader artist/title matches. No unrelated fillers in Music. */
    fun music(query: String, songs: List<SongItem>): List<SongItem> {
        val ranked = rank(query, songs).filter {
            SearchQuality.musicEligible(it.title, query, it.isVideoSong) && score(query, it) > 0
        }
        val full = ranked.filter { matches(query, it) }
        val withCredit = full.any { strong(query, it) && SearchQuality.creditHits(query, it.artists.map { a -> a.name }) > 0 }
        return if (full.isNotEmpty()) {
            if (withCredit) full.filter { SearchQuality.creditHits(query, it.artists.map { a -> a.name }) > 0 } else full
        } else ranked
    }

    /** In a live query every typed term must match title or artist; the last term may be unfinished. */
    fun suggestions(query: String, songs: List<SongItem>): List<SongItem> =
        rank(query, songs).filter {
            SearchQuality.musicEligible(it.title, query, it.isVideoSong) && matches(query, it, partial = true)
        }
}
