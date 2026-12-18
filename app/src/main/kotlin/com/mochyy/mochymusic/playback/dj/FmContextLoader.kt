package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.os.SystemClock
import com.mochyy.mochymusic.catalog.AdaptiveGenreCache
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.ui.player.info.SongAbout
import com.mochyy.mochymusic.ui.player.info.SongAboutLoader
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** One bounded, cancellable metadata job for current and next track; no extra service or API key. Main thread only. */
internal class FmContextLoader(
    private val app: Context,
    private val database: MusicDatabase,
    private val scope: CoroutineScope,
    private val historyAllowed: () -> Boolean = { true }
) {
    private val artistKnowledge = FmArtistKnowledge(app,database,historyAllowed)
    private val recordings by lazy { AdaptiveGenreCache(app) }
    fun artistFact(song: MediaMetadata) = artistKnowledge.select(song)
    fun consumeArtistFact(fact: FmContextFact) = artistKnowledge.consume(fact)
    private data class Key(val id: String, val title: String, val artists: List<String>, val album: String?)
    private data class Entry(val snapshot: FmContextSnapshot, val at: Long, val complete: Boolean)
    private val cache = LinkedHashMap<Key, Entry>()
    private var wanted = emptyList<Key>()
    private var job: Job? = null
    private var lastCheckAt = -1000L
    private var lastCurrentId: String? = null
    private var lastNextId: String? = null

    private fun key(song: MediaMetadata) = Key(song.id, song.title, song.artists.map { it.name }, song.album?.title)
    private fun cached(song: MediaMetadata): FmContextSnapshot? =
        cache[key(song)]?.takeIf { SystemClock.elapsedRealtime() - it.at in 0L..(if (it.complete) 900_000L else 60_000L) }?.snapshot

    fun snapshot(song: MediaMetadata): FmContextSnapshot {
        val result = if (OfflineMode.isOn) local(song) else cached(song) ?: local(song)
        return if (result.genre?.source == "MusicBrainz" && !historyAllowed()) result.copy(genre = null) else result
    }

    /** Reuse the live native query and its partial cache. No parallel provider requests. */
    suspend fun opening(song: MediaMetadata, contextual: Boolean, artistEnabled: Boolean, genreEnabled: Boolean):
        Pair<FmContextSnapshot, FmContextFact?> {
        val bio = if (contextual && artistEnabled && historyAllowed())
            artistKnowledge.cachedOpening(song) ?: artistKnowledge.select(song) else null
        val stored = cached(song)
        fun native() = SongAboutLoader.peek(song)
        var about = native()
        if (contextual && !OfflineMode.isOn && job?.isActive == true && stored == null && bio == null &&
            about?.factsDone != true && about?.wiki == null && about?.genius == null && about?.musixmatch == null) {
            withTimeoutOrNull(1050L) {
                while (job?.isActive == true && !OfflineMode.isOn && cached(song) == null) {
                    delay(70L)
                    about = native()
                    if (about?.factsDone == true || about?.wiki != null || about?.genius != null ||
                        about?.musixmatch != null || about?.module != null) break
                }
            }
        }
        var result = if (about != null) merge(song, about) else cached(song) ?: local(song)
        if (genreEnabled && result.genre == null && historyAllowed()) {
            val tags = withContext(Dispatchers.IO) {
                try { recordings.genreTags(song) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { emptyList<String>() }
            }
            if (historyAllowed()) result = result.withRecordingGenres(tags)
        }
        if (!historyAllowed() && result.genre?.source == "MusicBrainz") result = result.copy(genre = null)
        return result to bio?.takeIf { historyAllowed() }
    }

    fun refresh(current: MediaMetadata, next: MediaMetadata?, artistEnabled: Boolean = true, forOpening: Boolean = false) {
        if (!artistEnabled) artistKnowledge.stop()
        val now = SystemClock.elapsedRealtime()
        if (!FmEfficiencyPolicy.contextCheckDue(now, lastCheckAt,
                lastCurrentId == current.id && lastNextId == next?.id)) return
        val mayFetch = !OfflineMode.isOn &&
            com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(app).metadataReserve
        val artistDue = artistEnabled && mayFetch && artistKnowledge.needsRefresh(current)
        if (!mayFetch) artistKnowledge.stop()
        val songs = listOfNotNull(current, next).distinctBy(::key)
        val keys = songs.map(::key)
        val alreadyCurrent = keys == wanted && (job?.isActive == true ||
            (!artistDue && (!mayFetch || songs.all { cached(it) != null })))
        if (!alreadyCurrent) stop()
        lastCheckAt = now
        lastCurrentId = current.id
        lastNextId = next?.id
        if (alreadyCurrent) return
        wanted = keys
        job = scope.launch {
            // Current artist information is useful now; speculative next-track metadata is lower priority.
            if (!forOpening && artistEnabled && artistDue) {
                try { artistKnowledge.refresh(current) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* unavailable history or metadata must never stop FM */ }
            }
            for (song in songs) {
                ensureActive()
                if (!mayFetch || OfflineMode.isOn ||
                    !com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.current(app).metadataReserve) break
                if (cached(song) != null) continue
                var partial: SongAbout? = null
                try {
                    withTimeoutOrNull(5_000L) {
                        SongAboutLoader.load(song, database, app, factsOnly = true).first {
                            partial = it
                            it.factsDone
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* keep any available factual metadata */ }
                ensureActive()
                if (OfflineMode.isOn) break
                val k = key(song)
                val snapshot = merge(song, partial)
                // Cache-only fallback. The learner already matched title, credits and duration.
                val tags = if (snapshot.genre == null && historyAllowed()) {
                    withContext(Dispatchers.IO) {
                        try { recordings.genreTags(song) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { emptyList<String>() }
                    }
                } else emptyList()
                ensureActive()
                if (OfflineMode.isOn) break
                val enriched = if (tags.isNotEmpty() && historyAllowed())
                    snapshot.withRecordingGenres(tags) else snapshot
                cache[k] = Entry(enriched, SystemClock.elapsedRealtime(), partial?.factsDone == true)
                while (cache.size > 12) cache.remove(cache.keys.first())
                if (forOpening && song.id == current.id && artistEnabled && artistDue && !OfflineMode.isOn) {
                    try { artistKnowledge.refresh(current) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* only enrich future sessions */ }
                }
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null; wanted = emptyList()
        lastCheckAt = -1000L; lastCurrentId = null; lastNextId = null
    }
    fun clear() { stop(); cache.clear(); artistKnowledge.stop() }

    private fun local(song: MediaMetadata) = FmContextSnapshot(
        trackId = song.id,
        title = song.title,
        artist = song.artists.joinToString(", ").takeIf { it.isNotBlank() },
        album = song.album?.title?.takeIf { it.isNotBlank() }?.let { FmValue(it, "Catálogo o biblioteca") }
    )

    private fun merge(song: MediaMetadata, a: SongAbout?): FmContextSnapshot {
        val base = local(song)
        if (a == null) return base
        val module = a.moduleName ?: "Módulo de metadatos"
        fun value(text: String?, source: String) = text?.trim()?.takeIf { it.isNotEmpty() }?.let { FmValue(it, source) }
        fun names(list: List<String>?, source: String) = value(list?.take(3)?.joinToString(", "), source)
        fun year(date: String?, source: String) = date?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }?.let { FmValue(it, source) }
        val release = listOfNotNull(value(a.module?.releaseDate,module), value(a.musixmatch?.releaseDate,"Musixmatch"),
            value(a.wiki?.releaseDate,"Wikipedia"), value(a.genius?.releaseDate,"Genius"))
            .firstOrNull { com.mochyy.mochymusic.utils.MusicKnowledge.date(it.value) != null }
        return base.copy(
            releaseDate = release,
            album = value(a.libraryAlbum, "Biblioteca") ?: value(a.module?.album, module)
                ?: value(a.musixmatch?.album, "Musixmatch") ?: value(a.genius?.album, "Genius") ?: base.album,
            year = year(a.module?.releaseDate, module) ?: year(a.musixmatch?.releaseDate, "Musixmatch")
                ?: year(a.wiki?.releaseDate, "Wikipedia") ?: year(a.genius?.releaseDate, "Genius")
                ?: a.libraryYear?.toString()?.let { FmValue(it, "Biblioteca") },
            genre = names(a.module?.genres, module) ?: names(a.musixmatch?.genres, "Musixmatch")
                ?: names(a.wiki?.genres, "Wikipedia") ?: names(a.genius?.genres, "Genius"),
            writers = names(a.module?.writers, module) ?: names(a.genius?.writers, "Genius") ?: names(a.wiki?.writers, "Wikipedia"),
            producers = names(a.module?.producers, module) ?: names(a.genius?.producers, "Genius") ?: names(a.wiki?.producers, "Wikipedia"),
            label = value(a.module?.label, module) ?: value(a.wiki?.label, "Wikipedia")
        )
    }
}
