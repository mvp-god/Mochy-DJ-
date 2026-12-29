package com.mochyy.mochymusic.ui.player.video

/** A reselected video starts afresh; different songs sharing a video never share a clock. */
data class VisualPlaybackKey(val songId: String, val videoId: String, val selectionRevision: Long, val occurrence: Long = 0L)

/** In-memory only, bounded, and confined to the existing video handler thread. */
internal class VisualPlaybackCheckpoint(private val capacity: Int = 8) {
    private val positions = LinkedHashMap<VisualPlaybackKey, Long>(capacity, 0.75f, true)

    fun save(key: VisualPlaybackKey, positionMs: Long) {
        positions[key] = positionMs.coerceAtLeast(0L)
        while (positions.size > capacity) positions.remove(positions.keys.first())
    }

    fun position(key: VisualPlaybackKey): Long? = positions[key]
}
