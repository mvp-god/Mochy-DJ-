package com.mochyy.mochymusic.playback.voice

import com.mochyy.mochymusic.models.MediaMetadata

/** Home's existing candidates only; no extra network calls, history, or provider. */
internal object LyraHomePicks {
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
