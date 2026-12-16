package com.mochyy.mochymusic.ui.player

import com.mochyy.mochymusic.lyrics.LyricsEntry

internal object MochiOverlayPolicy {
    fun visible(flagship: Boolean, expanded: Boolean, editor: Boolean, pageClosed: Boolean, heightDp: Float): Boolean =
        flagship && expanded && !editor && pageClosed && heightDp >= 600f

    fun activeIndex(lines: List<LyricsEntry>, position: Long): Int {
        if (lines.isEmpty() || position < lines.first().time) return -1
        val slot = tickerSlot(lines, position)
        return if (slot.kind == TickerSlot.LINE && lines.getOrNull(slot.index)?.text?.isNotBlank() == true)
            slot.index else -1
    }
}
