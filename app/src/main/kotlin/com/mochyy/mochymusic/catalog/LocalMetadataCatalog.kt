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
    private const val MAX_BYTES = 5L * 1024 * 1024 * 1024
    private const val RESERVE_BYTES = 256L * 1024 * 1024
    private val writes = Mutex()
    private fun file(context: Context) = File(context.filesDir, "mochi-metadata-v1.sqlite")
    fun bytes(context: Context): Long = file(context).length()

    // Bounded line reader: reject oversized or malformed input before allocating it all.
    private fun line(reader: BufferedReader): String? {
        val out = StringBuilder()
        while (true) {
            val c = reader.read()
            if (c == -1) return if (out.isEmpty()) null else out.toString()
            if (c == 10) return out.toString().trimEnd('\r')
            require(out.length < 2048) { "Invalid catalog row" }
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

    suspend fun install(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        writes.withLock {
            val target = file(context)
            val stage = File(context.filesDir, "mochi-metadata-v1.stage")
            check(!stage.exists() || stage.delete())
            require(context.filesDir.usableSpace > RESERVE_BYTES)
            var rows = 0
            try {
                SQLiteDatabase.openOrCreateDatabase(stage, null).use { db ->
                    db.disableWriteAheadLogging()
                    db.execSQL("CREATE TABLE tracks(title TEXT NOT NULL, artist TEXT NOT NULL, title_key TEXT NOT NULL, artist_key TEXT NOT NULL, UNIQUE(title_key,artist_key))")
                    db.compileStatement("INSERT OR IGNORE INTO tracks(title,artist,title_key,artist_key) VALUES(?,?,?,?)").use { insert ->
                        val stream = context.contentResolver.openInputStream(uri) ?: error("Cannot open catalog")
                        BufferedReader(decoded(stream).reader(Charsets.UTF_8), 65536).use { reader ->
                            require(line(reader)?.removePrefix("\uFEFF") == "title\tartist") { "Invalid catalog header" }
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
                                                require(fields.size == 2 && fields.all { it.isNotBlank() && it.length <= 500 })
                                                val title = SearchQuality.words(fields[0]).joinToString(" ")
                                                val artist = SearchQuality.words(fields[1]).joinToString(" ")
                                                if (title.isNotBlank() && artist.isNotBlank()) {
                                                    insert.clearBindings()
                                                    insert.bindString(1, fields[0])
                                                    insert.bindString(2, fields[1])
                                                    insert.bindString(3, title)
                                                    insert.bindString(4, artist)
                                                    if (insert.executeInsert() != -1L) rows++
                                                }
                                            }
                                        }
                                    }
                                    db.setTransactionSuccessful()
                                } finally { db.endTransaction() }
                                require(stage.length() <= MAX_BYTES && context.filesDir.usableSpace > RESERVE_BYTES) { "Catalog storage limit" }
                                if (finished) break
                            }
                        }
                    }
                    require(rows > 0) { "Empty catalog" }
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

    fun hint(context: Context, query: String): String? {
        val tokens = SearchQuality.words(query)
        val target = file(context)
        if (tokens.size < 2 || !target.isFile) return null
        // Bound both query work and candidate count; index by title + leading artist prefix.
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                for (split in 1 until minOf(tokens.size, 7)) {
                    for ((title, artist) in listOf(
                        tokens.take(split) to tokens.drop(split),
                        tokens.drop(split) to tokens.take(split)
                    )) {
                        val titleKey = title.joinToString(" ")
                        val prefix = artist.first().take(3)
                        if (prefix.length < 2) continue
                        db.rawQuery("SELECT title,artist FROM tracks WHERE title_key = ? AND artist_key >= ? AND artist_key < ? LIMIT 40",
                            arrayOf(titleKey, prefix, prefix + "\uFFFF")).use { cursor ->
                            while (cursor.moveToNext()) {
                                SearchQuality.canonicalHint(query, cursor.getString(0), listOf(cursor.getString(1)))?.let { return it }
                            }
                        }
                    }
                }
                null
            }
        } catch (_: Exception) { null }
    }
}
