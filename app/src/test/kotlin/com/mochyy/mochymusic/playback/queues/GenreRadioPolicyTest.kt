package com.mochyy.mochymusic.playback.queues

import com.mochyy.mochymusic.catalog.RadioGenrePolicy
import com.mochyy.mochymusic.catalog.RadioGenrePolicy.Family
import com.mochyy.mochymusic.catalog.RadioGenrePolicy.Affinity
import org.junit.Assert.*
import org.junit.Test

class GenreRadioPolicyTest {
    @Test fun normalizedGenres() {
        assertEquals(setOf(Family.REGGAETON,Family.RAP),RadioGenrePolicy.families(listOf("Reggaetón","Hip-Hop")))
    }
    @Test fun unknownMixedTagsRemainUnknown() {
        assertTrue(RadioGenrePolicy.families(listOf("hip hop","unknown regional genre")).isEmpty())
    }
    @Test fun unknownEvidenceNeverExcludes() {
        assertEquals(Affinity.UNKNOWN,RadioGenrePolicy.affinity(setOf(Family.BACHATA),emptySet()))
        assertEquals(Affinity.UNKNOWN,RadioGenrePolicy.affinity(emptySet(),setOf(Family.ROCK)))
    }
    @Test fun crossoversPreserved() {
        assertEquals(Affinity.COMPATIBLE,RadioGenrePolicy.affinity(setOf(Family.RAP,Family.DANCEHALL),setOf(Family.AFROBEATS)))
        assertEquals(Affinity.COMPATIBLE,RadioGenrePolicy.affinity(setOf(Family.BACHATA),setOf(Family.BACHATA,Family.SALSA)))
    }
    @Test fun incompatibleGenresExcludedEvenWhenPopular() {
        val rows = listOf(SmartRadioPolicy.Candidate("salsa",genres=setOf(Family.SALSA)),
            SmartRadioPolicy.Candidate("bachata",genres=setOf(Family.BACHATA)),
            SmartRadioPolicy.Candidate("unknown"))
        val result = SmartRadioPolicy.rank(rows,"seed",setOf("salsa","unknown"),emptySet(),emptySet(),null,setOf(Family.BACHATA)) { it }
        assertEquals(listOf("bachata","unknown"),result.map { it.id })
    }
    @Test fun noAnchorEvidencePreservesNativeCandidates() {
        val rows = listOf(SmartRadioPolicy.Candidate("rock",genres=setOf(Family.ROCK)),SmartRadioPolicy.Candidate("rap",genres=setOf(Family.RAP)))
        assertEquals(rows,SmartRadioPolicy.rank(rows,"seed",emptySet(),emptySet(),emptySet(),null) { it })
    }
}
