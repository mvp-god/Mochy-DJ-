package com.mochyy.mochymusic.ui.player.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.util.WeakHashMap

/** Main-thread, shared with both visual surfaces and lookup. One listener per audio
 * player, not per visible view. The listener does not retain the player. */
internal object VisualOccurrence {
    private var next = 0L
    private class Entry(initial: Long, initialSong: String?) : Player.Listener {
        var id by mutableLongStateOf(initial)
            private set
        private var song = initialSong
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val nextSong = mediaItem?.mediaId
            if (song != nextSong || reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                id = ++next
            }
            song = nextSong
        }
    }
    private val players = WeakHashMap<Player, Entry>()
    val leases = VisualSourceLeases()

    @Composable
    fun current(player: Player?): Long {
        val entry = remember(player) {
            player?.let { p ->
                players.getOrPut(p) {
                    Entry(++next, p.currentMediaItem?.mediaId).also(p::addListener)
                }
            }
        }
        return entry?.id ?: 0L
    }
}
