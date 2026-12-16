package com.mochyy.mochymusic.catalog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.system.Os
import com.mochyy.mochymusic.viewmodels.SearchQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/** User-selected metadata only. No audio, provider IDs, personal history or executable packs. */
internal object LocalMetadataCatalog {
    private const val MIB = 1024L * 1024
    private val allowedLimits = setOf(256, 512, 1024, 2048, 5120)
    private fun prefs(context: Context) = context.getSharedPreferences("mochi_catalog_settings", Context.MODE_PRIVATE)
    fun limitMiB(context: Context): Int = prefs(context).getInt("limitMiB", 1024).takeIf { it in allowedLimits } ?: 1024
    fun setLimitMiB(context: Context, limit: Int) {
        require(limit in allowedLimits)
        prefs(context).edit().putInt("limitMiB", limit).apply()
    }
    fun learningEnabled(context: Context): Boolean = prefs(context).getBoolean("learning", true)
    fun setLearningEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("learning", enabled).apply()
    }
    private const val RESERVE_BYTES = 256L * 1024 * 1024
    private val writes = Mutex()
    private val MBID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private fun file(context: Context) = File(context.filesDir, "mochi-metadata-v1.sqlite")
    fun bytes(context: Context): Long = file(context).length()

    // Bounded line reader: reject oversized or malformed input before allocating it all.
    private fun line(reader: BufferedReader): String? {
        val out = StringBuilder()
        while (true) {
            val c = reader.read()
            if (c == -1) return if (out.isEmpty()) null else out.toString()
            if (c == 10) return out.toString().trimEnd('\r')
            require(out.length < 2200) { "Invalid catalog row" }
            out.append(c.toChar())
        }
    }

    private fun decoded(stream: InputStream): InputStream {
        val input = PushbackInputStream(stream, 2)
        val first = input.read()
        val second = input.read()
        if (second >= 0) input.unread(second)
        if (first >= 0) input.unread(first)
        return if (first == 0x1f && second == 0x8b) GZIPInputStream(input) else input
    }

    suspend fun install(context: Context, uri: Uri, onProgress: (Int) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        writes.withLock {
            val maxBytes = limitMiB(context) * MIB
            val target = file(context)
            val stage = File(context.filesDir, "mochi-metadata-v1.stage")
            check(!stage.exists() || stage.delete())
            require(context.filesDir.usableSpace > RESERVE_BYTES)
            var rows = 0
            try {
                SQLiteDatabase.openOrCreateDatabase(stage, null).use { db ->
                    db.disableWriteAheadLogging()
                    db.execSQL("CREATE TABLE tracks(title TEXT NOT NULL, artist TEXT NOT NULL, title_key TEXT NOT NULL, artist_key TEXT NOT NULL, album TEXT NOT NULL, album_key TEXT NOT NULL, mbid TEXT NOT NULL, UNIQUE(title_key,artist_key,album_key,mbid))")
                    db.compileStatement("INSERT OR IGNORE INTO tracks(title,artist,title_key,artist_key,album,album_key,mbid) VALUES(?,?,?,?,?,?,?)").use { insert ->
                        val stream = context.contentResolver.openInputStream(uri) ?: error("Cannot open catalog")
                        BufferedReader(decoded(stream).reader(Charsets.UTF_8), 65536).use { reader ->
                            val header = line(reader)?.removePrefix("\uFEFF")
                            val rich = header == "title\tartist\talbum\tmbid"
                            require(rich || header == "title\tartist") { "Invalid catalog header" }
                            while (true) {
                                coroutineContext.ensureActive()
                                db.beginTransaction()
                                var finished = false
                                try {
                                    repeat(1000) {
                                        if (!finished) {
                                            val row = line(reader)
                                            if (row == null) finished = true
                                            else if (row.isNotBlank()) {
                                                val fields = row.split('\t')
                                                require(fields.size == (if (rich) 4 else 2) &&
                                                    fields.take(2).all { it.isNotBlank() && it.length <= 500 } &&
                                                    fields.all { it.length <= 500 })
                                                val album = if (rich) fields[2] else ""
                                                val mbid = if (rich) fields[3] else ""
                                                require(mbid.isEmpty() || mbid.matches(MBID)) { "Invalid recording MBID" }
                                                val title = SearchQuality.words(fields[0]).joinToString(" ")
                                                val artist = SearchQuality.words(fields[1]).joinToString(" ")
                                                if (title.isNotBlank() && artist.isNotBlank()) {
                                                    insert.clearBindings()
                                                    insert.bindString(1, fields[0])
                                                    insert.bindString(2, fields[1])
                                                    insert.bindString(3, title)
                                                    insert.bindString(4, artist)
                                                    insert.bindString(5, album)
                                                    insert.bindString(6, SearchQuality.words(album).joinToString(" "))
                                                    insert.bindString(7, mbid)
                                                    if (insert.executeInsert() != -1L) rows++
                                                }
                                            }
                                        }
                                    }
                                    db.setTransactionSuccessful()
                                } finally { db.endTransaction() }
                                require(stage.length() <= maxBytes && context.filesDir.usableSpace > RESERVE_BYTES) { "Catalog storage limit" }
                                if (rows % 1000 == 0 || finished) onProgress(rows)
                                if (finished) break
                            }
                        }
                    }
                    require(rows > 0) { "Empty catalog" }
                    db.execSQL("CREATE INDEX tracks_album ON tracks(album_key)")
                    db.execSQL("CREATE INDEX tracks_artist ON tracks(artist_key,title_key)")
                    require(stage.length() <= maxBytes && context.filesDir.usableSpace > RESERVE_BYTES)
                }
                coroutineContext.ensureActive()
                // Same filesystem atomic rename: keep the old index if parsing or cancellation fails.
                Os.rename(stage.absolutePath, target.absolutePath)
                rows
            } finally {
                stage.delete()
                File(stage.path + "-journal").delete()
            }
        }
    }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        writes.withLock {
            val target = file(context)
            check(!target.exists() || target.delete())
        }
    }

    // For a missing native album result, expand an exact album title only when
    // the catalog has one unambiguous artist credit. No fake playback IDs.
    fun albumHint(context: Context, query: String): String? {
        val key = SearchQuality.words(query).joinToString(" ")
        val target = file(context)
        if (key.length < 3 || !target.isFile) return null
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT album,artist FROM tracks WHERE album_key = ? GROUP BY artist_key LIMIT 2", arrayOf(key)).use { rows ->
                    if (!rows.moveToFirst()) return null
                    val hint = rows.getString(0) + " " + rows.getString(1)
                    if (rows.moveToNext()) null else hint
                }
            }
        } catch (_: Exception) { null } // Includes old v1 indexes without album columns.
    }

    // Last-resort discovery only: exact artist credit, indexed and bounded.
    // Canonical data supplies names, never a playback ID or a studio assertion.
    fun radioHints(context: Context, title: String, artist: String): List<CatalogHintPolicy.Row> {
        val key = SearchQuality.words(artist).joinToString(" ")
        val titleKey = SearchQuality.words(title).joinToString(" ")
        val target = file(context)
        if (key.length < 2 || !target.isFile) return emptyList()
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val indexed = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='index' AND name='tracks_artist'", null)
                    .use { it.moveToFirst() }
                if (!indexed) return emptyList()
                val result = mutableListOf<CatalogHintPolicy.Row>()
                for ((op, bound) in listOf(">" to titleKey, "<" to titleKey)) {
                    db.rawQuery("SELECT DISTINCT title,artist FROM tracks WHERE artist_key = ? AND title_key $op ? ORDER BY title_key LIMIT 24",
                        arrayOf(key,bound)).use { cursor ->
                        while (cursor.moveToNext()) result.add(CatalogHintPolicy.Row(cursor.getString(0),cursor.getString(1)))
                    }
                }
                result.distinctBy { SearchQuality.words(it.title) }.filter {
                    SearchQuality.words(it.title) != SearchQuality.words(title) &&
                        !SearchQuality.alternate(it.title,title)
                }.take(12)
            }
        } catch (_: Exception) { emptyList() }
    }

    // A unique exact catalog recording is only a hint; the network result must
    // still match the full credits and duration before its genres are accepted.
    fun recordingHint(context: Context, title: String, artists: List<String>): String? {
        val target = file(context)
        if (!target.isFile || artists.isEmpty()) return null
        val titleKey = SearchQuality.words(title).joinToString(" ")
        val credits = SearchQuality.words(artists.joinToString(" ")).joinToString(" ")
        if (titleKey.isBlank() || credits.isBlank()) return null
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT DISTINCT mbid FROM tracks WHERE artist_key=? AND title_key=? AND mbid<>'' LIMIT 2",
                    arrayOf(credits,titleKey)).use { cursor ->
                    if (!cursor.moveToFirst()) null else {
                        val id = cursor.getString(0)
                        if (cursor.moveToNext() || !id.matches(MBID)) null else id
                    }
                }
            }
        } catch (_: Exception) { null }
    }

    fun hint(context: Context, query: String): String? {
        val splits = CatalogHintPolicy.splits(query)
        val target = file(context)
        if (splits.isEmpty() || !target.isFile) return null
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val exact = mutableListOf<CatalogHintPolicy.Row>()
                for (split in splits) {
                    val prefix = split.artist.take(3)
                    if (prefix.length < 2) continue
                    db.rawQuery("SELECT DISTINCT title,artist FROM tracks WHERE title_key = ? AND artist_key >= ? AND artist_key < ? LIMIT 41",
                        arrayOf(split.title, prefix, prefix + "\uFFFF")).use { cursor ->
                        if (cursor.count > 40) return null // too ambiguous, leave native search alone
                        while (cursor.moveToNext()) exact.add(CatalogHintPolicy.Row(cursor.getString(0), cursor.getString(1)))
                    }
                }
                CatalogHintPolicy.choose(query, exact)?.let { return it }
                if (exact.isNotEmpty()) return null
                // A title typo may be repaired only against a full artist credit and
                // an indexed lookup. No scan of the entire catalog or old v1 files.
                val indexed = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='index' AND name='tracks_artist'", null)
                    .use { it.moveToFirst() }
                if (!indexed) return null
                val near = mutableListOf<CatalogHintPolicy.Row>()
                for (split in splits.filter { it.title.count { c -> c == ' ' } >= 2 }) {
                    db.rawQuery("SELECT DISTINCT title,artist FROM tracks WHERE artist_key = ? LIMIT 2001",
                        arrayOf(split.artist)).use { cursor ->
                        if (cursor.count > 2000) return null
                        while (cursor.moveToNext()) near.add(CatalogHintPolicy.Row(cursor.getString(0), cursor.getString(1)))
                    }
                }
                CatalogHintPolicy.choose(query, near)
            }
        } catch (_: Exception) { null }
    }
}
