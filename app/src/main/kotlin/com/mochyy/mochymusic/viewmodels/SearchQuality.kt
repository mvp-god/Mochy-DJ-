package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.catalog.MusicIdentity
import com.mochyy.mochymusic.catalog.RecordingIdentity
import com.mochyy.mochymusic.playback.queues.StudioEditionPolicy
import java.text.Normalizer
import java.util.Locale

/** Search relevance only; does not change radio, catalog endpoints, or the selected recording. */
internal object SearchQuality {
    private val marks = Regex("\\p{M}+")
    private val breaks = Regex("[^\\p{L}\\p{N}]+")
    private val alternateMarkers = listOf("nightcore", "slowed", "sped up", "karaoke", "cover", "tribute", "tributo", "remix", "en vivo", "en directo", "live at", "live in", "live from", "live on", "live version", "live recording", "instrumental")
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

    // Match a whole artist credit, never a token inside an unrelated artist name.
    private fun titleCore(title: String): List<String> {
        val cleaned = StudioEditionPolicy.cleanTitle(title)
        // Only strip explicit featured-artist annotations, not ordinary words in song titles.
        val feature = Regex("(?i)\\s*[\\[(](?:feat\\.?|featuring|ft\\.?|con|with)\\s+[^\\])]+[\\])]\\s*$")
        return words(feature.replace(cleaned, ""))
    }

    private fun titleNearMatch(typed: List<String>, expected: List<String>): Boolean {
        if (typed == expected) return true
        if (expected.size < 3 || typed.size != expected.size) return false
        val differences = typed.zip(expected).filter { (a, b) -> a != b }
        return differences.size == 1 && differences.all { (a, b) ->
            a.length >= 2 && a.length == b.length && a.zip(b).count { (x, y) -> x != y } == 1
        }
    }

    fun exactPair(query: String, title: String, artists: List<String>): Boolean {
        val typed = words(query)
        val core = titleCore(title)
        if (core.isEmpty()) return false
        return artists.map(::words).filter { it.isNotEmpty() }.any { credit ->
            typed.size > credit.size && (
                (typed.take(credit.size) == credit && titleNearMatch(typed.drop(credit.size), core)) ||
                (typed.takeLast(credit.size) == credit && titleNearMatch(typed.dropLast(credit.size), core))
            )
        }
    }

    // Abbreviations must begin an artist credit, never an interior token.
    private fun aliasWord(a: String, b: String): Boolean {
        if (a == b || (a.length >= 3 && b.startsWith(a))) return true
        fun ending(s: String) = if (s.length >= 4 && s.endsWith("ie")) s.dropLast(2) + "y" else s
        return a.length >= 4 && b.length >= 4 && ending(a) == ending(b)
    }

    fun partialPair(query: String, title: String, artists: List<String>): Boolean {
        val typed = words(query)
        val core = titleCore(title)
        if (core.isEmpty() || typed.size <= core.size) return false
        val terms = when {
            typed.take(core.size) == core -> typed.drop(core.size)
            typed.takeLast(core.size) == core -> typed.dropLast(core.size)
            else -> return false
        }
        return artists.map(::words).any { credit ->
            terms.size <= credit.size && terms.zip(credit).all { (a,b) -> aliasWord(a,b) }
        }
    }

    fun canonicalHint(query: String, title: String, artists: List<String>): String? {
        if (alternate(title, query) || !partialPair(query, title, artists)) return null
        val typed = words(query)
        val core = titleCore(title)
        val terms = if (typed.take(core.size) == core) typed.drop(core.size) else typed.dropLast(core.size)
        val credit = artists.firstOrNull { artist ->
            val names = words(artist)
            terms.size <= names.size && terms.zip(names).all { (a,b) -> aliasWord(a,b) }
        } ?: return null
        return (words(credit) + core).joinToString(" ").takeIf { words(it) != typed }
    }

    fun alternateNativeQuery(query: String): String? {
        val typed = words(query)
        if (typed.size !in 2..6) return null
        return (typed.takeLast(1) + typed.dropLast(1)).joinToString(" ").takeIf { words(it) != typed }
    }

    fun recoveryQuery(query: String, title: String, artists: List<String>): String? {
        canonicalHint(query, title, artists)?.let { return it }
        if (!exactPair(query, title, artists) || alternate(title, query)) return null
        val typed = words(query)
        val core = titleCore(title)
        val credit = artists.map(::words).firstOrNull { candidate ->
            candidate.isNotEmpty() && typed.size > candidate.size &&
                ((typed.take(candidate.size) == candidate && titleNearMatch(typed.drop(candidate.size), core)) ||
                    (typed.takeLast(candidate.size) == candidate && titleNearMatch(typed.dropLast(candidate.size), core)))
        } ?: return null
        // One canonical native retry, never a cascade of external providers.
        val first = credit + core
        val second = core + credit
        return (if (first == typed) second else first).takeIf { it != typed }?.joinToString(" ")
    }

    fun credible(query: String, title: String, artists: List<String>): Boolean {
        val typed = words(query)
        if (typed.isEmpty()) return false
        if (exactPair(query, title, artists) || partialPair(query, title, artists) || typed == words(title) || typed == titleCore(title) ||
            artists.any { words(it) == typed }) return true
        // A multi-term query sharing some artist tokens is not a title-only match.
        if (creditHits(query, artists) > 0 && !containsPhrase(words(title), typed)) return false
        return matchesAll(query, title, artists)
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
            (if (album) 35 else 0) + (if (titleWords == words(query)) 75 else 0) +
            (if (exactPair(query, title, artists)) 1700 else if (partialPair(query, title, artists)) 900 else 0) -
            (if (video) 200 else 0) - (if (alternate(title, query)) 400 else 0)).coerceAtLeast(1)
    }

    fun strong(query: String, title: String, artists: List<String>, audio: Boolean): Boolean =
        audio && !alternate(title, query) &&
            (exactPair(query, title, artists) || words(title) == words(query) || titleCore(title) == words(query))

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
    fun credible(query: String, song: SongItem): Boolean =
        SearchQuality.credible(query, song.title, song.artists.map { it.name })
    fun exactPair(query: String, song: SongItem): Boolean =
        SearchQuality.exactPair(query, song.title, song.artists.map { it.name })
    fun recoveryQuery(query: String, songs: List<SongItem>): String? =
        rank(query, songs).firstNotNullOfOrNull {
            SearchQuality.recoveryQuery(query, it.title, it.artists.map { a -> a.name })
        }
    fun matches(query: String, song: SongItem, partial: Boolean = false): Boolean =
        SearchQuality.matchesAll(query, song.title, song.artists.map { it.name }, partial)
    fun rank(query: String, songs: List<SongItem>): List<SongItem> =
        songs.distinctBy { it.id }.sortedByDescending { score(query, it) }

    // Collapse equivalent editions only in the highlighted shelf, not the native result list.
    fun exactMatches(query: String, songs: List<SongItem>): List<SongItem> {
        val found = mutableListOf<SongItem>()
        fun identity(s: SongItem) = RecordingIdentity(s.title, s.artists.map { it.name }, s.duration, album = s.album?.name)
        for (candidate in rank(query, songs).filter { strong(query, it) }) {
            if (found.none { MusicIdentity.same(identity(it), identity(candidate)) }) found.add(candidate)
            if (found.size == 8) break
        }
        return found
    }

    /** Exact matches outrank broader artist/title matches. Preserve native recall. */
    fun music(query: String, songs: List<SongItem>): List<SongItem> {
        val eligible = songs.distinctBy { it.id }.filter {
            SearchQuality.musicEligible(it.title, query, it.isVideoSong)
        }
        val ranked = rank(query, eligible)
        val full = ranked.filter { credible(query, it) }
        // A lyric fragment or translated query need not appear in the title.
        // Keep every eligible native result, including zero lexical overlap,
        // and give exact/credible results the first positions.
        return (full + ranked).distinctBy { it.id }
    }

    /** In a live query every typed term must match title or artist; the last term may be unfinished. */
    fun suggestions(query: String, songs: List<SongItem>): List<SongItem> =
        rank(query, songs).filter {
            SearchQuality.musicEligible(it.title, query, it.isVideoSong) &&
                (credible(query, it) || matches(query, it, partial = true))
        }
}
