package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class SmartRadioDiversityTest {
    private data class Track(val id: String, val artists: List<SmartRadioPolicy.ArtistIdentity>)
    private val anchor = SmartRadioPolicy.ArtistIdentity("seed", "Anchor")
    private fun same(id: Int) = Track("same$id", listOf(anchor))
    private fun other(id: Int) = Track("other$id", listOf(SmartRadioPolicy.ArtistIdentity("id$id", "Other$id")))
    private fun diversify(rows: List<Track>) = SmartRadioPolicy.diversify(rows, listOf(anchor)) { it.artists }

    @Test fun targetEightyFiveFifteenWhenSeventeenAlternativesExist() {
        val same = (1..12).map(::same)
        val other = (1..17).map(::other)
        val result = diversify(same + other)
        assertEquals(20, result.size)
        assertEquals(other, result.filter { it.id.startsWith("other") })
        assertEquals(same.take(3), result.filter { it.id.startsWith("same") })
        assertEquals(other.first(), result.first())
        assertFalse(result.zipWithNext().any { (a, b) -> a.id.startsWith("same") && b.id.startsWith("same") })
    }

    @Test fun sparseNativePageKeepsRunway() {
        val rows = (1..8).map(::same) + (1..2).map(::other)
        val result = diversify(rows)
        assertEquals(8, result.size)
        assertEquals(2, result.count { it.id.startsWith("other") })
        assertTrue(result.all { it in rows })
    }

    @Test fun allSameOrAllOtherRemainUnchanged() {
        val same = (1..15).map(::same)
        val other = (1..15).map(::other)
        assertEquals(same, diversify(same))
        assertEquals(other, diversify(other))
    }

    @Test fun artistIdWinsOverCoincidentNameAndCollaborationCounts() {
        val distinct = Track("different", listOf(SmartRadioPolicy.ArtistIdentity("different", "Anchor")))
        val collab = Track("collab", listOf(other(21).artists.single(), anchor))
        val related = (1..16).map(::other) + distinct
        val result = diversify(listOf(collab) + (1..5).map(::same) + related)
        assertTrue(distinct in result)
        assertTrue(collab in result)
        assertEquals(3, result.count { it == collab || it.id.startsWith("same") })
    }

    @Test fun unknownOrMissingAnchorLeavesExistingRank() {
        val rows = listOf(same(1), other(1), same(2), Track("unknown", emptyList()))
        assertEquals(rows, SmartRadioPolicy.diversify(rows, emptyList()) { it.artists })
    }
}
