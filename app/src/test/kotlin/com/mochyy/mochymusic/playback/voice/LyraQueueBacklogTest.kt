package com.mochyy.mochymusic.playback.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 A5 regression tests: bounded artist interleaving without consecutive blocks,
 * backlog deferral when tail is short/empty, shuffle-order preservation, pinned/CrossMix
 * protection, duplicate suppression, and session-reset cleanup.
 */
class LyraQueueBacklogTest {

    @Test fun tenOriginalsPlusFourArtistAInterleaveOnePerGapWithZeroConsecutiveA() {
        val original = (0..9).toList() // 0 = current, 1..9 = upcoming radio
        val artistA = (100..103).toList()
        val plan = LyraQueueMix.planBoundedInterleave(original, current = 0, priority = emptySet(), additions = artistA)
        assertEquals(4, plan.inserted.size)
        assertTrue(plan.deferred.isEmpty())
        assertEquals(original, plan.merged.filter { it < 100 })
        // Never two artist A tracks back-to-back
        for (i in 0 until plan.merged.lastIndex) {
            assertTrue("Consecutive artist A at $i", !(plan.merged[i] >= 100 && plan.merged[i + 1] >= 100))
        }
    }

    @Test fun twoOriginalsPlusTwentyArtistAInsertsAtMostOnePerGapAndDefersRest() {
        val original = listOf(0, 1, 2) // 0 = current, 2 upcoming radio tracks
        val artistA = (100..119).toList()
        val plan = LyraQueueMix.planBoundedInterleave(original, current = 0, priority = emptySet(), additions = artistA)
        assertEquals(2, plan.inserted.size)
        assertEquals(18, plan.deferred.size)
        assertEquals(original, plan.merged.filter { it < 100 })
        for (i in 0 until plan.merged.lastIndex) {
            assertTrue("No consecutive blocks allowed", !(plan.merged[i] >= 100 && plan.merged[i + 1] >= 100))
        }
    }

    @Test fun emptyTailDefersBacklogAndDrainsCleanlyWhenRadioRefills() {
        val backlog = LyraMixBacklog<String>(maxPending = 20)
        val original = listOf(0) // playing last track, no upcoming radio yet
        val artistA = (100..105).toList()
        val plan = LyraQueueMix.planBoundedInterleave(original, current = 0, priority = emptySet(), additions = artistA)
        assertEquals(1, plan.inserted.size)
        assertEquals(5, plan.deferred.size)

        val enqueued = backlog.enqueue(plan.deferred.map { "id_$it" }, { it }, existingKeys = setOf("id_100"))
        assertEquals(5, enqueued)
        assertEquals(5, backlog.pendingCount())

        // Duplicate enqueue is ignored
        assertEquals(0, backlog.enqueue(listOf("id_101", "id_102"), { it }, existingKeys = emptySet()))

        // Radio refills 3 new songs -> drain 3 slots
        val drained = backlog.drainForSlots(3, existingKeys = setOf("id_100"), keyOf = { it })
        assertEquals(listOf("id_101", "id_102", "id_103"), drained)
        assertEquals(2, backlog.pendingCount())

        // Explicit new session clears stale backlog
        backlog.clear()
        assertEquals(0, backlog.pendingCount())
    }

    @Test fun pinnedNextAndArmedCrossMixDeckStayIntactUnderShuffle() {
        val shuffled = listOf(4, 0, 2, 3, 1, 5) // 0=current, 2=pinned next / armed CrossMix deck
        val plan = LyraQueueMix.planBoundedInterleave(shuffled, current = 0, priority = setOf(2), additions = listOf(50, 51))
        assertEquals(2, plan.inserted.size)
        val curIdx = plan.merged.indexOf(0)
        assertEquals("Pinned/armed track 2 must remain immediately after current 0", 2, plan.merged[curIdx + 1])
        assertEquals(shuffled, plan.merged.filter { it < 50 })
    }
}
