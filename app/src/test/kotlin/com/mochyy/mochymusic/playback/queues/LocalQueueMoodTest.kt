package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class LocalQueueMoodTest {
    @Test fun knownAndDiscoveryDoNotOverlap() {
        for (familiar in listOf(true,false)) {
            assertNotEquals(LocalQueueMood.KNOWN.accepts(familiar), LocalQueueMood.DISCOVER.accepts(familiar))
        }
    }
    @Test fun generalAndRelatedDoNotPretendToMeasureHistory() {
        assertTrue(LocalQueueMood.ALL.accepts(false))
        assertTrue(LocalQueueMood.SIMILAR.accepts(true))
    }
}
