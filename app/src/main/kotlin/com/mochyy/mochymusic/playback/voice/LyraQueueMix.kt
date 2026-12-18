package com.mochyy.mochymusic.playback.voice

/** Merge distinct new entries without moving the existing playback order or explicitly pinned prefix. */
internal object LyraQueueMix {
    fun interleave(order: List<Int>, current: Int, priority: Set<Int>, additions: List<Int>): List<Int> {
        if (additions.isEmpty()) return order
        val currentPosition = order.indexOf(current)
        if (currentPosition < 0) return order + additions
        var boundary = currentPosition + 1
        while (boundary < order.size && order[boundary] in priority) boundary++
        val tail = order.size - boundary
        if (tail == 0) return order + additions
        val result = ArrayList<Int>(order.size + additions.size)
        result.addAll(order.subList(0, boundary))
        var inserted = 0
        for (slot in 1..tail) {
            result.add(order[boundary + slot - 1])
            // Spread the additions proportionally among existing upcoming songs, not in a front-loaded block.
            while (inserted < additions.size &&
                (inserted + 1L) * tail <= slot.toLong() * (additions.size + 1L)) {
                result.add(additions[inserted++])
            }
        }
        return result
    }
}
