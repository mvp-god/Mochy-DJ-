package com.mochyy.mochymusic.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.catalog.MusicIdentity
import com.mochyy.mochymusic.db.entities.Song
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.CatalogItem
import com.mochyy.mochymusic.module.catalog.SongItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/** Exact identities, never substring matching or an inferred genre. */
internal object RecommendationRejectionPolicy {
    fun artistKey(id: String?, name: String): String? =
        id?.takeIf { it.isNotBlank() }?.let { "id:" + it }
            ?: MusicIdentity.key(name).takeIf { it.isNotBlank() }?.let { "name:" + it }

    fun blockedArtist(blocked: Map<String, String>, id: String?, name: String): Boolean {
        val key = artistKey(id, name) ?: return false
        if (key in blocked) return true
        val normalized = MusicIdentity.key(name)
        if (normalized.isBlank()) return false
        return if (id.isNullOrBlank()) blocked.values.any { MusicIdentity.key(it) == normalized }
        else "name:" + normalized in blocked
    }

    fun songKey(title: String, artists: List<String>): String? {
        val t = MusicIdentity.key(title)
        val a = artists.map(MusicIdentity::key).filter { it.isNotBlank() }.distinct().sorted()
        if (t.isBlank() || a.isEmpty()) return null
        val raw = (listOf(t) + a).joinToString("\n") { it.length.toString() + ":" + it }
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 255) }
    }
}

/** Local preference storage. Only recommendation paths consult it; manual playback stays available. */
object NotRecommended {
    const val PREFS_NAME = "not_recommended"
    private const val KEY_SONGS = "songs"
    private const val KEY_ARTISTS = "blocked_artists_v1"
    private const val KEY_RECORDINGS = "blocked_recordings_v1"
    private lateinit var prefs: SharedPreferences
    @Volatile private var cached: Set<String>? = null
    @Volatile private var cachedArtists: Map<String, String>? = null
    @Volatile private var cachedRecordings: Set<String>? = null
    private val changeCount = MutableStateFlow(0)
    val changes: StateFlow<Int> get() = changeCount

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    val songs: Set<String>
        get() = cached ?: synchronized(this) {
            cached ?: prefs.getStringSet(KEY_SONGS, null).orEmpty().toSet().also { cached = it }
        }
    val artists: Map<String, String>
        get() = cachedArtists ?: synchronized(this) {
            cachedArtists ?: prefs.getStringSet(KEY_ARTISTS, null).orEmpty()
                .filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }
                .also { cachedArtists = it }
        }
    private val recordings: Set<String>
        get() = cachedRecordings ?: synchronized(this) {
            cachedRecordings ?: prefs.getStringSet(KEY_RECORDINGS, null).orEmpty().toSet().also { cachedRecordings = it }
        }

    operator fun contains(songId: String): Boolean = songId in songs
    @Synchronized fun add(songId: String) = save(songs + songId)
    @Synchronized fun remove(songId: String) = save(songs - songId)
    private fun save(next: Set<String>) {
        cached = next
        prefs.edit { putStringSet(KEY_SONGS, next) }
        changeCount.value++
    }
    data class SongRejection(val id: String, val newId: Boolean, val newRecording: String?)

    @Synchronized fun rejectSong(metadata: MediaMetadata): SongRejection {
        val key = RecommendationRejectionPolicy.songKey(metadata.title, metadata.artists.map { it.name })
        val result = SongRejection(metadata.id, metadata.id !in songs, key?.takeIf { it !in recordings })
        if (result.newId) save(songs + metadata.id)
        if (result.newRecording != null) {
            val next = recordings + result.newRecording
            cachedRecordings = next
            prefs.edit { putStringSet(KEY_RECORDINGS, next) }
            changeCount.value++
        }
        return result
    }

    @Synchronized fun undoSong(rejection: SongRejection) {
        if (rejection.newId) remove(rejection.id)
        rejection.newRecording?.let {
            val next = recordings - it
            cachedRecordings = next
            prefs.edit { putStringSet(KEY_RECORDINGS, next) }
            changeCount.value++
        }
    }

    @Synchronized fun blockArtist(artist: MediaMetadata.Artist): String? {
        val key = RecommendationRejectionPolicy.artistKey(artist.id, artist.name) ?: return null
        if (key in artists || '\t' in key || artist.name.isBlank()) return null
        saveArtists(artists + (key to artist.name.trim().replace('\t', ' ')))
        return key
    }
    @Synchronized fun unblockArtist(key: String) = saveArtists(artists - key)
    private fun saveArtists(next: Map<String, String>) {
        cachedArtists = next
        prefs.edit { putStringSet(KEY_ARTISTS, next.mapTo(HashSet()) { (key, name) -> "$key\t$name" }) }
        changeCount.value++
    }

    private fun blocked(id: String, title: String, credits: List<Pair<String?, String>>): Boolean =
        id in songs ||
            (recordings.isNotEmpty() && RecommendationRejectionPolicy.songKey(title, credits.map { it.second }) in recordings) ||
            (artists.isNotEmpty() && credits.any { RecommendationRejectionPolicy.blockedArtist(artists, it.first, it.second) })

    fun blocks(metadata: MediaMetadata): Boolean =
        blocked(metadata.id, metadata.title, metadata.artists.map { it.id to it.name })
    fun blocks(item: MediaItem): Boolean = item.mediaId in songs || item.metadata?.let(::blocks) == true
    fun blocks(song: Song): Boolean =
        blocked(song.id, song.song.title, song.artists.map { it.id to it.name })
    fun blocks(item: CatalogItem): Boolean = item.id in songs || (item is SongItem &&
        blocked(item.id, item.title, item.artists.map { it.id to it.name }))
}
