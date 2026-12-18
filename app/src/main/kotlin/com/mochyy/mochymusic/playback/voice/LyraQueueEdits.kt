package com.mochyy.mochymusic.playback.voice

import android.content.Context
import com.mochyy.mochymusic.catalog.AdaptiveGenreCache
import com.mochyy.mochymusic.constants.HideExplicitKey
import com.mochyy.mochymusic.constants.HideVideoSongsKey
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.utils.NotRecommended
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Edits are separate from requests to start playback. A missing target is a no-op. */
internal object LyraQueueEdits {
    enum class Action { Add, Keep, Remove }
    data class Edit(val action: Action, val target: String, val next: Boolean = false)

    fun parse(raw: String): Edit? {
        val input = LyraCommands.cleanInput(raw).replace(Regex("\\s+"), " ")
        val nextPattern = Regex(" (?:despu[eé]s de (?:esta|este|la canci[oó]n actual|esta canci[oó]n)|a continuaci[oó]n|next|after this(?: song)?)$", RegexOption.IGNORE_CASE)
        val next = nextPattern.containsMatchIn(input)
        val text = input.replace(nextPattern, "").trim()
        val action = when (LyraCommands.normalized(text.substringBefore(' '))) {
            "agrega", "agregar", "anade", "anadir", "suma", "add", "append" -> Action.Add
            "reproduce", "reproduceme", "pon", "toca", "play" -> if (next) Action.Add else return null
            "conserva", "conservar", "manten", "deja", "keep" -> Action.Keep
            "quita", "quitar", "elimina", "retira", "remove" -> Action.Remove
            else -> return null
        }
        val target = text.substringAfter(' ', "")
            .replace(Regex("^(?:(?:a|de) la (?:cola|lista) |s[oó]lo |solamente |only |m[aá]s )+", RegexOption.IGNORE_CASE), "")
            .replace(Regex(" (?:(?:a|de) la (?:cola|lista)|(?:to|from) (?:the )?queue)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:de|a) ", RegexOption.IGNORE_CASE), "canciones de ")
            .trim()
        return Edit(action, target, next = next && action == Action.Add)
    }

    // null means insufficient evidence: never discard unknown recordings on a Keep.
    fun matches(request: LyraRequest.Native, song: MediaMetadata, tags: List<String>): Boolean? {
        val key = LyraCommands.normalized(request.query)
        val artist = song.artists.any { LyraCommands.normalized(it.name) == key }
        val title = LyraCommands.normalized(song.title)
        return when (request.kind) {
            LyraRequest.Kind.Genre -> if (tags.none { LyraContextPolicy.genreQuery(it) in LyraCommands.genres }) null
                else LyraContextPolicy.matchesGenre(request.query, tags)
            LyraRequest.Kind.Artist -> artist.takeIf { song.artists.isNotEmpty() }
            LyraRequest.Kind.Song -> song.artists.any { "$title ${LyraCommands.normalized(it.name)}" == key }
                .takeIf { song.artists.isNotEmpty() && title.isNotBlank() }
            LyraRequest.Kind.Search -> if (title == key || artist) true
                else if (title.isBlank() || song.artists.isEmpty()) null else false
            else -> null
        }
    }

    fun removals(action: Action, evidence: Map<Int, Boolean?>): List<Int> {
        if (action == Action.Add || true !in evidence.values) return emptyList()
        return evidence.filterValues { it == (action == Action.Remove) }.keys.toList()
    }

    suspend fun apply(
        edit: Edit, player: PlayerConnection, context: Context, database: MusicDatabase,
        candidates: List<MediaMetadata>,
    ): Boolean {
        if (edit.target.isBlank()) return false
        val request = LyraCommands.parse("Reproduce ${edit.target}") as? LyraRequest.Native ?: return false
        val snapshot = player.queueSnapshot.value
        val app = context.applicationContext
        if (edit.action == Action.Add) {
            val additions = withTimeoutOrNull(15_000L) {
                withContext(Dispatchers.IO) {
                    val cache = if (request.kind == LyraRequest.Kind.Genre) AdaptiveGenreCache(app) else null
                    val existing = snapshot.items.mapTo(hashSetOf()) { it.mediaId }
                    val hideExplicit = app.dataStore.get(HideExplicitKey, false)
                    val hideVideos = app.dataStore.get(HideVideoSongsKey, false)
                    fun eligible(songs: List<MediaMetadata>, multi: Boolean) = LyraHomePicks.select(
                        songs, null, hideExplicit, hideVideos, { it.id in existing || NotRecommended.blocks(it) },
                        limit = if (multi && !edit.next) 20 else 1,
                    )
                    val pool = candidates.take(100)
                    val key = LyraCommands.normalized(request.query)
                    val knownTitle = request.kind == LyraRequest.Kind.Search &&
                        pool.any { LyraCommands.normalized(it.title) == key }
                    val knownArtist = request.kind == LyraRequest.Kind.Search && !knownTitle &&
                        pool.any { song -> song.artists.any { LyraCommands.normalized(it.name) == key } }
                    val resolved = if (knownArtist) request.copy(kind = LyraRequest.Kind.Artist) else request
                    val multi = resolved.kind == LyraRequest.Kind.Artist || resolved.kind == LyraRequest.Kind.Genre
                    val local = eligible(pool.filter {
                        if (knownTitle) LyraCommands.normalized(it.title) == key
                        else matches(resolved, it, cache?.genreTags(it).orEmpty()) == true
                    }, multi)
                    if (local.isNotEmpty() && (!multi || edit.next || local.size >= 5)) return@withContext local
                    val picker = VoicePicker(app, database)
                    suspend fun fetch(wanted: LyraRequest.Native): List<MediaMetadata> {
                        val queue = picker.queueForLyra(wanted) ?: return emptyList()
                        return if (queue is ListQueue) queue.items.take(80).mapNotNull { it.metadata }
                            else listOfNotNull(queue.preloadItem)
                    }
                    // Bare artist names must add several verified songs, not one arbitrary song or a radio.
                    if (resolved.kind == LyraRequest.Kind.Search && !knownTitle) {
                        val artistRequest = resolved.copy(kind = LyraRequest.Kind.Artist, exclusive = true)
                        val artistSongs = withTimeoutOrNull(6_000L) { fetch(artistRequest) }.orEmpty()
                            .filter { matches(artistRequest, it, emptyList()) == true }
                        if (artistSongs.isNotEmpty()) return@withContext eligible(artistSongs, true)
                    }
                    val exact = if (resolved.kind == LyraRequest.Kind.Search) resolved.copy(kind = LyraRequest.Kind.Song)
                        else resolved.copy(exclusive = true)
                    val online = withTimeoutOrNull(7_000L) { fetch(exact) }.orEmpty()
                    val verified = if (exact.kind == LyraRequest.Kind.Artist)
                        online.filter { matches(exact, it, emptyList()) == true } else online
                    // For one recording use only the preload item; never append its radio.
                    eligible(local + verified, multi)
                }
            }.orEmpty()
            if (additions.isEmpty() || player.queueSnapshot.value !== snapshot) return false
            val media = additions.map(MediaMetadata::toMediaItem)
            return if (edit.next) {
                player.playNext(media)
                true
            } else player.addLyraMixed(media)
        }
        if (snapshot.currentIndex !in snapshot.items.indices) return false
        val start = snapshot.currentIndex + 1
        if (snapshot.items.size - start !in 1..200) return false
        val upcoming = snapshot.items.subList(start, snapshot.items.size)
        val windows = player.queueWindows.value
        val ids = withContext(Dispatchers.IO) {
            val cache = if (request.kind == LyraRequest.Kind.Genre) AdaptiveGenreCache(app) else null
            val evidence = upcoming.mapIndexed { index, item ->
                val window = windows.getOrNull(start + index)?.takeIf {
                    it.uid.hashCode() == item.uid && it.mediaItem.mediaId == item.mediaId
                }
                item.uid to window?.mediaItem?.metadata?.let { matches(request, it, cache?.genreTags(it).orEmpty()) }
            }.toMap()
            removals(edit.action, evidence)
        }
        if (ids.isEmpty() || player.queueSnapshot.value !== snapshot) return false
        player.removeQueueItems(ids)
        return true
    }
}
