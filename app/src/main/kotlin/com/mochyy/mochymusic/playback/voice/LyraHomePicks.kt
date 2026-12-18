package com.mochyy.mochymusic.playback.voice

import android.content.Context
import com.mochyy.mochymusic.constants.PauseListenHistoryKey
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.models.toMediaMetadata
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Rerank existing picks on demand. Never store speech, queries or a second history. */
internal object LyraHomePicks {
    suspend fun personalize(
        candidates: List<MediaMetadata>, database: MusicDatabase, context: Context,
    ): List<MediaMetadata> = try {
        withTimeoutOrNull(500L) {
            withContext(Dispatchers.IO) {
                if (candidates.size < 2 || context.dataStore.get(PauseListenHistoryKey, false)) return@withContext candidates
                val since = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
                val favorites = database.mostPlayedSongs(fromTimeStamp = since, limit = 40).first()
                rank(candidates, favorites.map { it.toMediaMetadata() })
            }
        } ?: candidates
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        candidates
    }

    internal fun rank(candidates: List<MediaMetadata>, history: List<MediaMetadata>): List<MediaMetadata> {
        if (history.isEmpty()) return candidates
        val familiar = history.asSequence().flatMap { it.artists.asSequence() }
            .mapNotNull { it.id?.takeIf(String::isNotBlank) }.toSet()
        val overplayed = history.take(8).mapTo(hashSetOf()) { it.id }
        // Keep the input shuffle for ties and leave every other slot for discovery.
        val (repeats, fresh) = candidates.take(200).distinctBy { it.id }.partition { it.id in overplayed }
        val (known, other) = fresh.partition { song -> song.artists.any { it.id != null && it.id in familiar } }
        return buildList {
            for (i in 0 until maxOf(known.size, other.size)) {
                known.getOrNull(i)?.let { add(it) }
                other.getOrNull(i)?.let { add(it) }
            }
            addAll(repeats)
            addAll(candidates.drop(200))
        }
    }

    /** Select one eligible native recommendation. Never use the current queue or local history as a fallback. */
    fun surpriseSeed(
        recommendations: List<MediaMetadata>, currentId: String?, hideExplicit: Boolean,
        hideVideos: Boolean, blocked: (MediaMetadata) -> Boolean,
    ): MediaMetadata? = select(
        recommendations.filterNot { it.id.startsWith("LOCAL_") || it.id.startsWith("svc:") },
        currentId, hideExplicit, hideVideos, blocked, limit = 1,
    ).firstOrNull()

    fun select(
        candidates: List<MediaMetadata>,
        currentId: String?,
        hideExplicit: Boolean,
        hideVideos: Boolean,
        blocked: (MediaMetadata) -> Boolean,
        limit: Int = 20,
    ): List<MediaMetadata> = candidates.asSequence()
        .filter { it.id.isNotBlank() && it.id != currentId }
        .filterNot(blocked)
        .filter { !hideExplicit || !it.explicit }
        .filter { !hideVideos || !it.isVideoSong }
        .distinctBy { it.id }
        .take(limit.coerceIn(1, 30))
        .toList()
}
