package com.mochyy.mochymusic.ui.screens.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreLocalPolicyTest {
    @Test fun sameDayProducesAStableFiniteMix() {
        val tracks = (1..100).toList()
        val mix = QoreLocalPolicy.dailyMix(tracks, 20806L)
        assertEquals(50, mix.size)
        assertEquals(mix, QoreLocalPolicy.dailyMix(tracks, 20806L))
        assertEquals(mix.size, mix.toSet().size)
        assertTrue(mix.all { it in tracks })
    }

    @Test fun localMixDoesNotInventTracksOrChangeSource() {
        val tracks = listOf("a", "b", "c")
        val result = QoreLocalPolicy.dailyMix(tracks, 1L)
        assertEquals(tracks.toSet(), result.toSet())
        assertEquals(listOf("a", "b", "c"), tracks)
        assertTrue(QoreLocalPolicy.dailyMix(emptyList<String>(), 1L).isEmpty())
        assertTrue(QoreLocalPolicy.dailyMix(tracks, 1L, -1).isEmpty())
    }

    @Test fun rankingExcludesUnplayedTracksAndUsesPlayTime() {
        val tracks = listOf(1L, 0L, 70L, 10L, -1L)
        assertEquals(listOf(70L, 10L, 1L), QoreLocalPolicy.mostPlayed(tracks, { it }))
        assertEquals(listOf(70L, 10L), QoreLocalPolicy.mostPlayed(tracks, { it }, 2))
    }

    @Test fun rankingHandlesEmptyAndNonPositiveLimits() {
        assertTrue(QoreLocalPolicy.mostPlayed(emptyList<Long>(), { it }).isEmpty())
        assertTrue(QoreLocalPolicy.mostPlayed(listOf(50L), { it }, 0).isEmpty())
        assertTrue(QoreLocalPolicy.mostPlayed(listOf(50L), { it }, -5).isEmpty())
    }
}
