package com.mochyy.mochymusic.catalog

import android.content.Context
import android.os.SystemClock
import com.mochyy.mochymusic.models.MediaMetadata
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONObject

/** Optional, bounded metadata enrichment; only called after an eligible listened track.
 * No playback IDs, accounts, history timestamps or audio are transmitted. */
internal class AdaptiveGenreCache(private val context: Context) {
    private val prefs = context.getSharedPreferences("mochi_recording_genres_v1", Context.MODE_PRIVATE)
    private val memory = UniversalRecordingMemory.get(context)
    private val worker = Mutex()
    private var lastRequest = -2000L
    private var lastAttempt = -60000L
    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private fun identity(meta: MediaMetadata) = RecordingIdentity(meta.title,meta.artists.map { it.name },meta.duration,album=meta.album?.title)
    private fun key(meta: MediaMetadata): String {
        val text = listOf(MusicIdentity.key(meta.title), meta.artists.map { MusicIdentity.key(it.name) }.sorted().joinToString("|"),
            meta.duration.toString(), MusicIdentity.key(meta.album?.title.orEmpty())).joinToString("\u0000")
        return "r:" + MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun read(k: String): JSONObject? = memory.read(k) ?: try { prefs.getString(k,null)?.let { JSONObject(it) } } catch (_: Exception) { null }
    fun genres(meta: MediaMetadata?): Set<RadioGenrePolicy.Family> = RadioGenrePolicy.families(genreTags(meta))
    fun genreTags(meta: MediaMetadata?): List<String> {
        if (meta == null || !LocalMetadataCatalog.learningEnabled(context)) return emptyList()
        val item = read(key(meta)) ?: return emptyList()
        if (item.optLong("until") < System.currentTimeMillis()) return emptyList()
        val values = item.optJSONArray("genres") ?: return emptyList()
        return (0 until values.length()).map { values.optString(it) }
    }
    private fun save(k: String, meta: MediaMetadata, id: String?, genres: List<String>, days: Int) {
        val entry = JSONObject().put("until",System.currentTimeMillis()+days*86400000L)
            .put("mbid",id.orEmpty()).put("genres",org.json.JSONArray(genres))
        if (memory.save(k,entry,meta.title,meta.artists.map { it.name }))
            prefs.edit().remove(k).apply()
    }
    private suspend fun request(path: String, allowed: () -> Boolean): JSONObject? {
        val wait = 1100L - (SystemClock.elapsedRealtime() - lastRequest)
        if (wait > 0) delay(wait)
        if (!allowed() || !LocalMetadataCatalog.learningEnabled(context)) return null
        lastRequest = SystemClock.elapsedRealtime()
        val connection = URL("https://musicbrainz.org/ws/2/"+path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.setRequestProperty("User-Agent","MochiDJ/2.7.1 (https://github.com/mvp-god/Mochy-DJ-)")
            connection.setRequestProperty("Accept","application/json")
            if (connection.responseCode != 200) return null
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                val result = StringBuilder()
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    if (result.length+n > 524288) return null
                    result.append(buffer,0,n)
                }
                JSONObject(result.toString())
            }
        } finally { connection.disconnect() }
    }
    private fun matches(meta: MediaMetadata, item: JSONObject): Boolean {
        val credits = item.optJSONArray("artist-credit") ?: return false
        val names = (0 until credits.length()).mapNotNull { i ->
            credits.optJSONObject(i)?.let { it.optString("name").ifBlank { it.optJSONObject("artist")?.optString("name").orEmpty() } }
        }
        val length = item.optInt("length",0)
        if (length <= 0 || names.isEmpty()) return false
        // Recording search has no reliable album equivalence. Never match live or
        // alternate versions solely from overlapping artists.
        return MusicIdentity.same(identity(meta),RecordingIdentity(item.optString("title"),names,(length+500)/1000,album=meta.album?.title))
    }
    private fun quoted(s: String) = "\"" + s.replace("\\","\\\\").replace("\"","\\\"") + "\""
    suspend fun learn(meta: MediaMetadata, allowed: () -> Boolean) {
        if (meta.duration <= 0 || meta.title.isBlank() || meta.title.length > 250 ||
            meta.artists.isEmpty() || meta.artists.size > 6 || meta.artists.any { it.name.isBlank() || it.name.length > 180 } ||
            meta.localUri != null || meta.id.startsWith("LOCAL_") || !allowed() ||
            !LocalMetadataCatalog.learningEnabled(context) || !worker.tryLock()) return
        try {
            val k = key(meta)
            val now = System.currentTimeMillis()
            val existing = read(k)
            if (existing != null && existing.optLong("until") > now) {
                // Lazy migration preserves the old cache without an expensive first-run import.
                if (prefs.contains(k) && memory.save(k,existing,meta.title,meta.artists.map { it.name }))
                    prefs.edit().remove(k).apply()
                return
            }
            val day = now / 86400000L
            val count = if (prefs.getLong("_day",-1)==day) prefs.getInt("_count",0) else 0
            if (count >= 24 || SystemClock.elapsedRealtime()-lastAttempt < 60000L) return
            lastAttempt = SystemClock.elapsedRealtime()
            prefs.edit().putLong("_day",day).putInt("_count",count+1).apply()
            val hint = LocalMetadataCatalog.recordingHint(context,meta.title,meta.artists.map { it.name })
            val id = hint ?: run {
                val query = "recording:"+quoted(meta.title)+" AND "+meta.artists.joinToString(" AND ") { "artist:"+quoted(it.name) }
                val result = request("recording?fmt=json&limit=10&query="+URLEncoder.encode(query,"UTF-8"),allowed) ?: return
                val rows = result.optJSONArray("recordings") ?: return
                val ids = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i) }
                    .filter { matches(meta,it) }.map { it.optString("id") }.filter { it.matches(uuid) }.distinct()
                ids.singleOrNull()
            }
            if (id == null) { if (allowed()) save(k,meta,null,emptyList(),2); return }
            val detail = request("recording/"+id+"?fmt=json&inc=genres+artist-credits",allowed) ?: return
            if (!allowed() || !LocalMetadataCatalog.learningEnabled(context)) return
            if (!matches(meta,detail)) { save(k,meta,null,emptyList(),2); return }
            val raw = detail.optJSONArray("genres")
            val values = if (raw == null) emptyList() else (0 until raw.length()).mapNotNull { i ->
                raw.optJSONObject(i)?.takeIf { it.optInt("count",0)>0 }?.optString("name")?.takeIf { it.isNotBlank() && it.length<=100 }
            }.distinct().take(16)
            save(k,meta,id,values,if (values.isEmpty()) 7 else 90)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* optional enrichment must never interrupt playback */ }
        finally { worker.unlock() }
    }
}
