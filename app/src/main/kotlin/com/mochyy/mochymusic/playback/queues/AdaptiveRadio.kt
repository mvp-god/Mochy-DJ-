package com.mochyy.mochymusic.playback.queues

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.module.catalog.SearchFilter
import com.mochyy.mochymusic.module.catalog.SongItem
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Optional metadata-only fallback. Native catalog and its category endpoints are untouched. */
internal object AdaptiveRadio {
    internal data class Track(val title: String, val artist: String, val match: Int)
    private val gate = Mutex()
    private data class Entry(val at: Long, val rows: List<Track>)
    private val cache = LinkedHashMap<String, Entry>(16, .75f, true)
    private var nextRequest = 0L
    private var blockedUntil = 0L
    private val marks = Regex("\\p{M}+")
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")
    private val editions = Regex("(?i)\\b(cover|karaoke|tribute|remix|nightcore|sped up|slowed|en vivo|live at|live from)\\b")
    fun prefs(context: Context) = context.getSharedPreferences("mochy_adaptive_radio", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("soundalike", false)
    fun key(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase(Locale.ROOT)
        .replace(marks, "").replace(punctuation, " ").trim()
    fun same(title: String, artist: String, otherTitle: String, otherArtist: String): Boolean =
        key(title).isNotEmpty() && key(artist).isNotEmpty() && key(title) == key(otherTitle) && key(artist) == key(otherArtist)
    fun eligible(seedTitle: String, seedArtist: String, row: Track): Boolean =
        row.match in 70..100 && row.title.isNotBlank() && row.artist.isNotBlank() &&
            !editions.containsMatchIn(row.title) && !same(seedTitle, seedArtist, row.title, row.artist)
    internal fun select(seedTitle: String, seedArtist: String, rows: List<Track>): List<Track> =
        rows.filter { eligible(seedTitle, seedArtist, it) }.distinctBy { key(it.artist) + "|" + key(it.title) }.take(6)

    suspend fun fallback(seed: MediaMetadata?): List<MediaItem> {
        if (seed == null || seed.id.startsWith("LOCAL_")) return emptyList()
        val artist = seed.artists.joinToString(", ") { it.name }
        if (artist.isBlank() || seed.title.isBlank()) return emptyList()
        val provider = CatalogBackend.activeModuleId ?: return emptyList()
        return try {
            withTimeoutOrNull(8500L) {
                val rows = list(seed.title, artist)
                val selected = select(seed.title, artist, rows)
                val results = mutableListOf<MediaItem>()
                // Resolve at most six candidates, two at once; keep order and accept only matching studio recordings.
                for (pair in selected.chunked(2)) {
                    val found = coroutineScope { pair.map { row -> async(Dispatchers.IO) {
                        withTimeoutOrNull(1800L) {
                            val songs = CatalogBackend.search(row.title + " " + row.artist, SearchFilter.FILTER_SONG)
                                .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
                            songs.firstOrNull { song -> !song.isVideoSong && song.album != null &&
                                same(row.title, row.artist, song.title, song.artists.joinToString(", ") { it.name }) }?.toMediaItem()
                        }
                    } }.awaitAll() }
                    results.addAll(found.filterNotNull())
                    if (results.size >= 4) break
                }
                if (CatalogBackend.activeModuleId != provider) emptyList()
                else results.filter { it.mediaId != seed.id }.distinctBy { it.mediaId }
            }.orEmpty()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    }

    private suspend fun list(title: String, artist: String): List<Track> {
        // Never queue competing requests behind a slow optional provider.
        if (!gate.tryLock()) return emptyList()
        try {
            val k = key(title) + "|" + key(artist)
            val now = SystemClock.elapsedRealtime()
            cache[k]?.takeIf { now - it.at < 600_000L }?.let { return it.rows }
            if (now < nextRequest || now < blockedUntil) return emptyList()
            nextRequest = now + 6000L
            val rows = withContext(Dispatchers.IO) {
                fun enc(s: String) = URLEncoder.encode(s.take(300), "UTF-8")
                val url = "https://soundalike.yassin.app/api/mobile/similar?title=" + enc(title) +
                    "&artist=" + enc(artist) + "&k=12&lang=same&list=main&platform=spotify"
                val conn = URL(url).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 2500
                    conn.readTimeout = 3000
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("Accept", "application/json")
                    conn.setRequestProperty("User-Agent", "Mochy-DJ/1.0-experimental")
                    val status = conn.responseCode
                    if (status == 429) {
                        blockedUntil = SystemClock.elapsedRealtime() + (conn.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(60L,3600L) ?: 120L) * 1000L
                        return@withContext emptyList<Track>()
                    }
                    if (status !in 200..299) return@withContext emptyList<Track>()
                    val raw = conn.inputStream.bufferedReader().use { reader ->
                        val out = StringBuilder()
                        val buffer = CharArray(4096)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = reader.read(buffer)
                            if (n < 0) break
                            if (out.length + n > 512_000) return@withContext emptyList<Track>()
                            out.append(buffer, 0, n)
                        }
                        out.toString()
                    }
                    val root = JSONObject(raw)
                    val engine = root.optJSONObject("engine") ?: return@withContext emptyList<Track>()
                    if (!root.optBoolean("ok") || engine.optString("list") != "main" ||
                        !same(title, artist, engine.optString("matched_title"), engine.optString("matched_artist"))) return@withContext emptyList<Track>()
                    val results = root.optJSONArray("results") ?: return@withContext emptyList<Track>()
                    (0 until minOf(results.length(), 50)).mapNotNull { i ->
                        val row = results.optJSONObject(i) ?: return@mapNotNull null
                        Track(row.optString("title"), row.optString("artist"), row.optInt("match", -1))
                    }
                } finally { conn.disconnect() }
            }
            if (rows.isNotEmpty()) cache[k] = Entry(SystemClock.elapsedRealtime(), rows)
            while (cache.size > 32) cache.remove(cache.keys.first())
            return rows
        } finally { gate.unlock() }
    }
}
