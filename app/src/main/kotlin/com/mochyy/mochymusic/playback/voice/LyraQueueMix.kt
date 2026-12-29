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

    /** 3.5.10 A5: Result of a bounded interleave that never forms artist blocks. */
    data class BoundedInterleavePlan(
        val merged: List<Int>,
        val inserted: List<Int>,
        val deferred: List<Int>,
    )

    /**
     * Inserts at most [maxPerGap] addition between consecutive existing upcoming tracks
     * (and at most [maxImmediate] total), preserving [current], [priority] prefix (pinned next
     * or armed CrossMix deck), and exact relative order of existing radio songs. Any excess
     * additions are returned in [BoundedInterleavePlan.deferred] for bounded backlog insertion.
     */
    fun planBoundedInterleave(
        order: List<Int>,
        current: Int,
        priority: Set<Int>,
        additions: List<Int>,
        maxImmediate: Int = 6,
        maxPerGap: Int = 1,
    ): BoundedInterleavePlan {
        if (additions.isEmpty()) return BoundedInterleavePlan(order, emptyList(), emptyList())
        val currentPosition = order.indexOf(current)
        if (currentPosition < 0) {
            val take = additions.take(maxImmediate.coerceAtLeast(1))
            return BoundedInterleavePlan(order + take, take, additions.drop(take.size))
        }
        var boundary = currentPosition + 1
        while (boundary < order.size && order[boundary] in priority) boundary++
        val tail = order.size - boundary
        val immediateLimit = if (tail == 0) 1 else minOf(additions.size, maxImmediate.coerceAtLeast(1), tail * maxPerGap.coerceAtLeast(1))
        val immediate = additions.take(immediateLimit)
        val deferred = additions.drop(immediateLimit)
        val merged = interleave(order, current, priority, immediate)
        return BoundedInterleavePlan(merged, immediate, deferred)
    }
}

/** Bounded FIFO backlog for deferred Lyra mixed additions, cleared on explicit session change. */
internal class LyraMixBacklog<T>(private val maxPending: Int = 20) {
    private val queue = ArrayDeque<T>()
    private val keys = HashSet<String>()

    @Synchronized fun enqueue(items: List<T>, keyOf: (T) -> String, existingKeys: Set<String>): Int {
        var added = 0
        for (item in items) {
            if (queue.size >= maxPending) break
            val k = keyOf(item)
            if (k in existingKeys || !keys.add(k)) continue
            queue.addLast(item)
            added++
        }
        return added
    }

    @Synchronized fun drainForSlots(availableGaps: Int, existingKeys: Set<String>, keyOf: (T) -> String): List<T> {
        if (availableGaps <= 0 || queue.isEmpty()) return emptyList()
        val out = ArrayList<T>(availableGaps)
        while (out.size < availableGaps && queue.isNotEmpty()) {
            val next = queue.removeFirst()
            val k = keyOf(next)
            keys.remove(k)
            if (k !in existingKeys) out += next
        }
        return out
    }

    @Synchronized fun clear() {
        queue.clear()
        keys.clear()
    }

    @Synchronized fun pendingCount(): Int = queue.size
}
