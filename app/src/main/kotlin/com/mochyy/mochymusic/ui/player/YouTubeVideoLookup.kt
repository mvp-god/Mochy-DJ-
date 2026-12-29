// video lookup and timeline alignment backed solely by whichever catalog .mochypck is installed

package com.mochyy.mochymusic.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.constants.YtVideoBackgroundLyricsSyncKey
import com.mochyy.mochymusic.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.module.catalog.WatchEndpoint
import com.mochyy.mochymusic.songedit.SongEdits
import com.mochyy.mochymusic.utils.VideoStreams
import com.mochyy.mochymusic.utils.rememberPreference
import com.mochyy.mochymusic.utils.toVideoStreams
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mochyy.mochymusic.ui.player.video.VisualOccurrence
import com.mochyy.mochymusic.ui.player.video.VisualPlaybackKey

data class OfficialMusicVideo(
    val videoId: String,
    val streams: VideoStreams,
)

@Immutable
class SongVideo(
    val videoId: String,
    val streams: VideoStreams,
    val positionAt: ((songPositionMs: Long) -> Long)?,
    val selectionRevision: Long = 0L,
    val songId: String = videoId,
    val syncWithSong: Boolean = true,
)

object YouTubeVideoUrlCache {
    private const val maxSize = 64
    private val map = LinkedHashMap<String, OfficialMusicVideo>(maxSize, 0.75f, true)

    @Synchronized
    fun contains(mediaId: String): Boolean = map[mediaId]?.streams?.isExpired == false

    @Synchronized
    fun get(mediaId: String): OfficialMusicVideo? = map[mediaId]

    // Refresh only existing aliases for this exact video. No new keys or persistent cache.
    @Synchronized
    fun refresh(videoId: String, streams: VideoStreams) {
        if (streams.isExpired || streams.videoId != videoId) return
        map.entries.forEach { entry ->
            if (entry.value.videoId == videoId && entry.value.streams.expiresAtMs <= streams.expiresAtMs) {
                entry.setValue(OfficialMusicVideo(videoId, streams))
            }
        }
    }

    @Synchronized
    fun invalidateVideo(videoId: String) {
        if (videoId.isBlank()) return
        val it = map.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.videoId == videoId) it.remove()
        }
    }

    @Synchronized
    fun put(mediaId: String, video: OfficialMusicVideo) {
        if (mediaId.isBlank()) return
        map[mediaId] = video
        while (map.size > maxSize) {
            val it = map.entries.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            } else break
        }
    }
}

suspend fun findOfficialMusicVideo(title: String, artist: String): OfficialMusicVideo? {
    for (videoId in findVideoCandidates(title,artist)) {
        val streams = kotlinx.coroutines.withTimeoutOrNull(3500L) {
            CatalogBackend.resolveVideoStreams(videoId).getOrNull()?.toVideoStreams()
        } ?: continue
        return OfficialMusicVideo(videoId,streams)
    }
    return null
}

private val ArtistNameSeparators = Regex("""\s*(?:,|&|×|\bx\b|\bfeat\.?|\bft\.?|\bfeaturing\b|\bwith\b)\s*""", RegexOption.IGNORE_CASE)

private fun normalizedArtistNames(raw: String): List<String> =
    raw.split(ArtistNameSeparators).map(::normalizeCanvasArtistName).filter { it.isNotBlank() }

suspend fun ownMusicVideo(mediaId: String): OfficialMusicVideo? =
    CatalogBackend.resolveVideoStreams(mediaId).getOrNull()?.toVideoStreams()?.let { OfficialMusicVideo(mediaId, it) }

suspend fun findOfficialMusicVideoId(title: String, artist: String): String? =
    findVideoCandidates(title,artist,allowRelated = false).firstOrNull()

private suspend fun findVideoCandidates(title: String, artist: String, allowRelated: Boolean = true): List<String> {
    if (title.isBlank() || artist.isBlank() || !CatalogBackend.isAvailable.value) return emptyList()
    val key = listOf(CatalogBackend.activeModuleId,title,artist,allowRelated.toString()).joinToString("|")
    OfficialVideoIdCache.get(key)?.let { return it }
    val queries = listOf("$title $artist","$title $artist video oficial", "$title ${normalizedArtistNames(artist).firstOrNull().orEmpty()} official music video").distinct()
    val candidates = mutableListOf<Pair<String,Int>>()
    for (query in queries) {
        val result = kotlinx.coroutines.withTimeoutOrNull(3500L) {
            CatalogBackend.search(query,SearchFilter.FILTER_VIDEO).getOrNull()
        } ?: continue
        for (candidate in result.items.filterIsInstance<SongItem>().take(40)) {
            val rank = CinematicVideoPolicy.rank(title,normalizedArtistNames(artist),candidate.title,
                candidate.artists.flatMap { normalizedArtistNames(it.name) },
                candidate.musicVideoType == WatchEndpoint.MUSIC_VIDEO_TYPE_OMV) ?: continue
            if (allowRelated || rank == 2) candidates += candidate.id to rank
        }
        if (candidates.count { it.second == 2 } >= 2) break
    }
    val ids = candidates.sortedByDescending { it.second }.map { it.first }.distinct().take(5)
    if (ids.isNotEmpty()) OfficialVideoIdCache.put(key,ids)
    return ids
}

private object OfficialVideoIdCache {
    private val map = LinkedHashMap<String,List<String>>(64,0.75f,true)
    @Synchronized fun get(key: String): List<String>? = map[key]
    @Synchronized fun put(key: String, ids: List<String>) {
        map[key] = ids
        if (map.size > 64) map.remove(map.keys.first())
    }
}

@Immutable
class SongVideoLookup(val video: SongVideo?, val searching: Boolean, val selectionRevision: Long = 0L)

@Composable
fun rememberSongVideo(
    mediaId: String,
    title: String,
    artist: String,
    isVideoSong: Boolean,
    enabled: Boolean,
): SongVideo? = rememberSongVideoLookup(mediaId, title, artist, isVideoSong, enabled).video

@Composable
fun rememberSongVideoLookup(
    mediaId: String,
    title: String,
    artist: String,
    isVideoSong: Boolean,
    enabled: Boolean,
    independent: Boolean = false,
): SongVideoLookup {
    val edits by SongEdits.all.collectAsState()
    val revisions by SongEdits.videoSelectionRevisions.collectAsState()
    val revision = revisions[mediaId] ?: 0L
    val connection = LocalPlayerConnection.current
    val occurrence = VisualOccurrence.current(runCatching { connection?.player }.getOrNull())
    val occurrenceKey = LookupOccurrence(occurrence, mediaId, revision)
    val pick = edits[mediaId]?.let { if (it.noVideo) NoVideoPick else it.videoId }
    var found by remember(occurrenceKey, pick, enabled, isVideoSong, revision) {
        mutableStateOf(if (enabled) occurrenceSources.get(occurrenceKey) ?: cachedVideo(mediaId, isVideoSong) else null)
    }
    var searching by remember(occurrenceKey, pick, enabled, isVideoSong, revision) { mutableStateOf(enabled && found == null) }
    LaunchedEffect(occurrenceKey, title, artist, enabled, isVideoSong, pick, revision) {
        if (!enabled || pick == NoVideoPick || mediaId.isBlank() || !CatalogBackend.isAvailable.value) {
            found = null
            searching = false
            return@LaunchedEffect
        }
        if (found != null) {
            occurrenceSources.put(occurrenceKey, found)
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(LookupSettleMs)
        found = occurrenceLookupLock.withLock {
            if (occurrenceSources.contains(occurrenceKey)) occurrenceSources.get(occurrenceKey)
            else lookUpVideo(mediaId, title, artist, isVideoSong).also {
                occurrenceSources.put(occurrenceKey, it)
            }
        }
        if (found == null && pick != null && pick != NoVideoPick)
            com.mochyy.mochymusic.ui.player.video.VisualPlaybackDiagnostics.manualFailure()
        searching = false
    }
    val video = found
    val syncPreference by rememberPreference(YtVideoBackgroundLyricsSyncKey, defaultValue = true)
    val syncWithSong = !independent && syncPreference
    // Off means no audio or lyric mapping work, not just a different mapping.
    val positionAt = if (video != null && syncWithSong) rememberVideoTimeline(mediaId, video.videoId) else null
    val songVideo = remember(video, positionAt, revision, mediaId, syncWithSong) {
        video?.let { SongVideo(it.videoId, it.streams, positionAt, revision, mediaId, syncWithSong) }
    }
    return remember(songVideo, searching, revision) { SongVideoLookup(songVideo, searching, revision) }
}

// A lookup result (including an unavailable source) belongs to the actual
// playback occurrence, not the lifespan of a Compose surface.
private data class LookupOccurrence(val occurrence: Long, val songId: String, val revision: Long)
private object occurrenceSources {
    private val map = LinkedHashMap<LookupOccurrence, OfficialMusicVideo?>(12, .75f, true)
    fun contains(key: LookupOccurrence) = map.containsKey(key)
    fun get(key: LookupOccurrence) = map[key]
    fun put(key: LookupOccurrence, value: OfficialMusicVideo?) {
        map[key] = value
        while (map.size > 12) map.remove(map.keys.first())
    }
}
private val occurrenceLookupLock = Mutex()

internal fun rememberRenewedVisualSource(key: VisualPlaybackKey, streams: VideoStreams) {
    occurrenceSources.put(LookupOccurrence(key.occurrence, key.songId, key.selectionRevision),
        OfficialMusicVideo(key.videoId, streams))
}

private const val LookupSettleMs = 500L
private const val NoVideoPick = "none"

private fun videoCacheKey(mediaId: String, isVideoSong: Boolean): String {
    val picked = SongEdits.of(mediaId)?.videoId
    return when {
        picked != null -> "pick:$picked"
        isVideoSong -> "self:$mediaId"
        else -> mediaId
    }
}

private fun cachedVideo(mediaId: String, isVideoSong: Boolean): OfficialMusicVideo? {
    if (SongEdits.of(mediaId)?.noVideo == true) return null
    val key = videoCacheKey(mediaId, isVideoSong)
    return if (YouTubeVideoUrlCache.contains(key)) YouTubeVideoUrlCache.get(key) else null
}

fun hasFoundVideo(mediaId: String, isVideoSong: Boolean): Boolean = cachedVideo(mediaId, isVideoSong) != null

private val lookupLock = Mutex()

internal suspend fun lookUpVideo(mediaId: String, title: String, artist: String, isVideoSong: Boolean): OfficialMusicVideo? =
    lookupLock.withLock {
        if (!CatalogBackend.isAvailable.value) return@withLock null
        val edit = SongEdits.of(mediaId)
        if (edit?.noVideo == true) return@withLock null
        val key = videoCacheKey(mediaId, isVideoSong)
        if (YouTubeVideoUrlCache.contains(key)) return@withLock YouTubeVideoUrlCache.get(key)
        val picked = edit?.videoId
        if (picked == null && !isVideoSong && (title.isBlank() || artist.isBlank())) return@withLock null
        val resolved = when {
            picked != null -> kotlinx.coroutines.withTimeoutOrNull(3_500L) { ownMusicVideo(picked) }
            isVideoSong -> ownMusicVideo(mediaId)
            else -> findOfficialMusicVideo(title, artist)
        }
        resolved?.let { YouTubeVideoUrlCache.put(key, it) }
        resolved
    }

@Composable
private fun rememberVideoTimeline(mediaId: String, videoId: String): ((Long) -> Long)? {
    val playerConnection = LocalPlayerConnection.current ?: return null
    if (videoId == mediaId) return null
    val currentLyrics by playerConnection.currentLyrics.collectAsState(initial = null)

    var lyricTimeline by remember(mediaId, videoId) { mutableStateOf<LyricVideoTimeline?>(null) }
    var audioMap by remember(mediaId, videoId) { mutableStateOf<com.mochyy.mochymusic.lyrics.SongVideoMap?>(null) }
    LaunchedEffect(mediaId, videoId, currentLyrics?.lyrics) {
        val lyricsRaw = currentLyrics?.lyrics?.takeIf { it.isNotBlank() && it != LYRICS_NOT_FOUND }
        val timeline = if (lyricsRaw == null) {
            null
        } else {
            val key = "$mediaId|$videoId|${lyricsRaw.hashCode()}"
            if (LyricVideoTimelineCache.contains(key)) {
                LyricVideoTimelineCache.get(key)
            } else {
                val built = try {
                    buildLyricVideoTimeline(videoId, lyricsRaw)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                LyricVideoTimelineCache.put(key, built)
                built
            }
        }
        val nextAudioMap = if (timeline == null) playerConnection.service.matchSongToVideo(mediaId, videoId) else null
        lyricTimeline = timeline
        audioMap = nextAudioMap
    }

    return remember(lyricTimeline, audioMap) {
        audioMap?.let { map -> { songMs: Long -> map.videoMsAt(songMs) } }
            ?: lyricTimeline?.let { timeline ->
                { songMs: Long -> timeline.videoMsAt(songMs + playerConnection.lyricsOffsetMs.value) }
            }
    }
}
