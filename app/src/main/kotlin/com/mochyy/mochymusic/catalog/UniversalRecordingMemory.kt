package com.mochyy.mochymusic.catalog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mochyy.mochymusic.viewmodels.SearchQuality
import org.json.JSONObject

/** Local learned metadata only. Separate from the imported snapshot and audio cache. */
internal class UniversalRecordingMemory private constructor(private val context: Context) :
    SQLiteOpenHelper(context.applicationContext, "mochi-recording-memory-v2.sqlite", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE recordings(k TEXT PRIMARY KEY, payload TEXT NOT NULL, until_ms INTEGER NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, title_key TEXT NOT NULL, mbid TEXT NOT NULL)")
        db.execSQL("CREATE INDEX recording_expiry ON recordings(until_ms)")
        db.execSQL("CREATE INDEX recording_title ON recordings(title_key)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun read(key: String): JSONObject? = runCatching {
        readableDatabase.rawQuery("SELECT payload FROM recordings WHERE k=? AND until_ms>?",
            arrayOf(key,System.currentTimeMillis().toString())).use {
            if (it.moveToFirst()) JSONObject(it.getString(0)) else null
        }
    }.getOrNull()

    fun save(key: String, payload: JSONObject, title: String, artists: List<String>): Boolean {
        if (!LocalMetadataCatalog.learningEnabled(context) ||
            context.filesDir.usableSpace < 256L * 1024L * 1024L) return false
        return runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val row = ContentValues().apply {
                    put("k",key)
                    put("payload",payload.toString())
                    put("until_ms",payload.optLong("until"))
                    put("title",title)
                    put("artist",artists.joinToString(" / "))
                    put("title_key",SearchQuality.words(title).joinToString(" "))
                    put("mbid",payload.optString("mbid"))
                }
                check(db.insertWithOnConflict("recordings",null,row,SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                db.execSQL("DELETE FROM recordings WHERE until_ms<=?",arrayOf(System.currentTimeMillis()))
                db.execSQL("DELETE FROM recordings WHERE k IN (SELECT k FROM recordings ORDER BY until_ms DESC,k LIMIT -1 OFFSET 50000)")
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            true
        }.getOrDefault(false)
    }

    /** Reuse verified MusicBrainz rows as query hints; never create playback IDs. */
    fun hint(query: String): String? {
        if (!LocalMetadataCatalog.learningEnabled(context)) return null
        return runCatching {
            val hints = mutableListOf<String>()
            val db = readableDatabase
            for (split in CatalogHintPolicy.splits(query)) {
                db.rawQuery("SELECT title,artist FROM recordings WHERE title_key=? AND mbid<>'' AND until_ms>? LIMIT 41",
                    arrayOf(split.title,System.currentTimeMillis().toString())).use { cursor ->
                    if (cursor.count > 40) return null
                    while (cursor.moveToNext()) {
                        val title = cursor.getString(0)
                        val artists = cursor.getString(1).split(" / ")
                        val hint = SearchQuality.canonicalHint(query,title,artists)
                            ?: SearchQuality.recoveryQuery(query,title,artists)
                        if (hint != null) hints.add(hint)
                    }
                }
            }
            hints.distinct().singleOrNull()
        }.getOrNull()
    }

    companion object {
        @Volatile private var instance: UniversalRecordingMemory? = null
        fun get(context: Context): UniversalRecordingMemory = instance ?: synchronized(this) {
            instance ?: UniversalRecordingMemory(context.applicationContext).also { instance = it }
        }
    }
}
