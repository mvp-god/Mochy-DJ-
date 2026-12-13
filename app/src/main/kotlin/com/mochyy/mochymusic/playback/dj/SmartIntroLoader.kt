package com.mochyy.mochymusic.playback.dj

import android.media.MediaMetadataRetriever
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.lyrics.LyricsUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import kotlin.math.ceil

/** One local DB read per queue entry, only if enabled. Keeps just the estimated boundary. */
internal class SmartIntroLoader(private val database: MusicDatabase, private val scope: CoroutineScope) {
    private var key: String? = null
    private var task: Job? = null
    var end: Long? = null
        private set
    fun load(entry: String, id: String) {
        if (key == entry) return
        clear()
        key = entry
        task = scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val raw = database.lyrics(id).first()?.lyrics
                    if (raw == null || raw.length > 64_000 || raw.isBlank()) null else {
                        val offset = database.song(id).first()?.song?.lyricsOffset ?: 0
                        val embedded = Regex("(?i)\\[offset:([+-]?\\d+)\\]").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val times = LyricsUtils.parseLyrics(raw).filter { it.text.isNotBlank() }.map { it.time }
                        SmartIntroWindow.end(times, offset, embedded)
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
            ensureActive()
            if (key == entry) end = result
        }
    }
    fun clear() { task?.cancel(); task = null; key = null; end = null }

    companion object {
        /** Metadata only, no extra decoding of music. Use minimum supported speech speed for a safe bound. */
        suspend fun speechDuration(files: List<File>): Long? = withContext(Dispatchers.IO) {
            var total = 0L
            for (file in files) {
                ensureActive()
                val retriever = MediaMetadataRetriever()
                val ms = try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } catch (_: Exception) { null } finally { runCatching { retriever.release() } }
                if (ms == null || ms !in 1L..45_000L) return@withContext null
                total += ceil(ms / 0.7).toLong() + 350L
                if (total > 60_000L) return@withContext null
            }
            total.takeIf { it > 0 }
        }
    }
}
