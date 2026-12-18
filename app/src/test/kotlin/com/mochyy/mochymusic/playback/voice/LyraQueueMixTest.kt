package com.mochyy.mochymusic.playback.voice

import org.junit.Assert.*
import org.junit.Test

class LyraQueueMixTest {
    @Test fun equalBatchesAlternateWithoutMovingCurrent() {
        assertEquals(listOf(0, 1, 4, 2, 5, 3, 6), LyraQueueMix.interleave(listOf(0, 1, 2, 3), 0, emptySet(), listOf(4, 5, 6)))
    }

    @Test fun preservesHistoryAndImmediateManualPriority() {
        assertEquals(listOf(0, 1, 2, 3, 4, 6, 5, 7), LyraQueueMix.interleave((0..5).toList(), 1, setOf(2, 3), listOf(6, 7)))
    }

    @Test fun preservesActualShuffledSequenceAndEveryItem() {
        val order = listOf(3, 0, 2, 4, 1)
        val result = LyraQueueMix.interleave(order, 0, setOf(2), listOf(5, 6))
        assertEquals(order, result.filter { it < 5 })
        assertEquals(listOf(3, 0, 2, 4, 5, 1, 6), result)
        assertEquals((0..6).toSet(), result.toSet())
    }

    @Test fun oneAdditionIsSpreadAmongLongerQueue() {
        assertEquals(listOf(0, 1, 2, 5, 3, 4), LyraQueueMix.interleave((0..4).toList(), 0, emptySet(), listOf(5)))
    }

    @Test fun noUpcomingSongsSimplyAppends() {
        assertEquals(listOf(0, 1, 2), LyraQueueMix.interleave(listOf(0, 1), 1, emptySet(), listOf(2)))
    }

    @Test fun manyAdditionsKeepExistingAndNewRelativeOrders() {
        val old = listOf(0, 1, 2)
        val new = (3..16).toList()
        val merged = LyraQueueMix.interleave(old, 0, emptySet(), new)
        assertEquals(old, merged.filter { it in old })
        assertEquals(new, merged.filter { it in new })
        assertEquals(old.size + new.size, merged.size)
        assertEquals(0, merged.first())
        assertEquals(1, merged[1])
    }

    @Test fun explicitNextDoesNotBecomeAnImmediateNewSession() {
        val edit = LyraQueueEdits.parse("Reproduce Prince Royce después de esta")
        assertEquals(LyraQueueEdits.Edit(LyraQueueEdits.Action.Add, "Prince Royce", next = true), edit)
        assertEquals(false, LyraQueueEdits.parse("Agrega Prince Royce")?.next)
        assertNull(LyraQueueEdits.parse("Reproduce Prince Royce"))
    }
}
