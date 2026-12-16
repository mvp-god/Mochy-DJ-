package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class SmartRadioPolicyTest {
    private fun c(id: String, year: Int? = null, known: Boolean = false) = SmartRadioPolicy.Candidate(id, year, known)
    private fun rank(rows: List<SmartRadioPolicy.Candidate>, popular: Set<String> = emptySet(),
        exposed: Set<String> = emptySet(), recent: Set<String> = emptySet(), year: Int? = null) =
        SmartRadioPolicy.rank(rows,"seed",popular,exposed,recent,year) { it }.map { it.id }

    @Test fun popularityCannotInjectUnrelatedCandidate() {
        assertEquals(listOf("hit","native"), rank(listOf(c("native"),c("hit")), setOf("hit","unrelated")))
    }
    @Test fun anchorAndDuplicateNeverReturn() {
        assertEquals(listOf("a","b"), rank(listOf(c("seed"),c("a"),c("a"),c("b"))))
    }
    @Test fun nativeOrderPreservedWithoutEvidence() {
        assertEquals(listOf("a","b","c"), rank(listOf(c("a"),c("b"),c("c"))))
    }
    @Test fun priorExposureChangesOrderWithoutDeletingHits() {
        assertEquals(listOf("b","a"), rank(listOf(c("a"),c("b")),setOf("a","b"),setOf("a")))
    }
    @Test fun actualRecentPlaysHaveSoftPenalty() {
        assertEquals(listOf("b","a"),rank(listOf(c("a"),c("b")),recent=setOf("a")))
    }
    @Test fun eraOnlyWhenKnown() {
        assertEquals(listOf("near","unknown","far"), rank(listOf(c("unknown"),c("far",2024),c("near",2009)),year=2008))
    }
    @Test fun familiarNativeCandidatePreferred() {
        assertEquals(listOf("known","unknown"),rank(listOf(c("unknown"),c("known",known=true))))
    }
    @Test fun confirmedHitBeatsUncorroboratedFamiliarCandidateAfterOneExposure() {
        assertEquals(listOf("hit","known"), rank(listOf(c("known",2008,true),c("hit",2008)),
            popular=setOf("hit"),exposed=setOf("hit"),year=2008))
    }
    @Test fun absentPopularityEvidenceDoesNotShrinkNativeQueue() {
        val rows = (1..25).map { c("native"+it) }
        assertEquals(rows.map { it.id },rank(rows))
    }
    @Test fun confirmedHitsStillRotateAfterRecentListening() {
        assertEquals(listOf("freshHit","oldHit"),rank(listOf(c("oldHit"),c("freshHit")),
            popular=setOf("oldHit","freshHit"),exposed=setOf("oldHit"),recent=setOf("oldHit")))
    }
    @Test fun memoryBoundedAndDeduplicated() {
        val old = (1..100).map { "old"+it }
        val remembered = SmartRadioPolicy.remember(old,listOf("new","new","old1"))
        assertEquals(80,remembered.size)
        assertEquals(listOf("new","old1"),remembered.take(2))
        assertEquals(80,remembered.distinct().size)
    }
    @Test fun anchorRestartNeverChangesProviderOrLoopsForever() {
        assertTrue(SmartRadioPolicy.canRestart(0,"yt","yt"))
        assertFalse(SmartRadioPolicy.canRestart(2,"yt","yt"))
        assertFalse(SmartRadioPolicy.canRestart(0,"yt","other"))
        assertFalse(SmartRadioPolicy.canRestart(0,null,null))
    }
    @Test fun pageDedupDoesNotReintroducePlayedQueue() {
        assertEquals(listOf("fresh"),SmartRadioPolicy.fresh(listOf("played","fresh","fresh"),setOf("played")) { it })
    }
}
