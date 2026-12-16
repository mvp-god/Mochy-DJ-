package com.mochyy.mochymusic.ui.player

import androidx.media3.common.Player

/** Read the real transport state: do not maintain a second UI-only mode. */
internal object PlaybackModeCycle {
    data class Mode(val repeat: Int, val shuffle: Boolean)
    fun next(repeat: Int, shuffle: Boolean): Mode = when {
        shuffle -> Mode(Player.REPEAT_MODE_OFF,false)
        repeat == Player.REPEAT_MODE_ALL -> Mode(Player.REPEAT_MODE_ONE,false)
        repeat == Player.REPEAT_MODE_ONE -> Mode(Player.REPEAT_MODE_OFF,true)
        else -> Mode(Player.REPEAT_MODE_ALL,false)
    }
}
