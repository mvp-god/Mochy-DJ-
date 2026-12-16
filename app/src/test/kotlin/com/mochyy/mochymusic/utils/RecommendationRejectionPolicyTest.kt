package com.mochyy.mochymusic.utils

import org.junit.Assert.*
import org.junit.Test

class RecommendationRejectionPolicyTest {
    @Test fun artistIdentityIsExact() {
        val blocked = mapOf("id:a" to "Artista")
        assertTrue(RecommendationRejectionPolicy.blockedArtist(blocked, "a", "Other spelling"))
        assertFalse(RecommendationRejectionPolicy.blockedArtist(blocked, "b", "Artista"))
        assertFalse(RecommendationRejectionPolicy.blockedArtist(blocked, null, "Artista invitado"))
    }
    @Test fun missingIdsUseNormalizedExactName() {
        assertTrue(RecommendationRejectionPolicy.blockedArtist(mapOf("id:a" to "Ártista"), null, "artista"))
        assertTrue(RecommendationRejectionPolicy.blockedArtist(mapOf("name:artista" to "Artista"), "a", "Ártista"))
        assertFalse(RecommendationRejectionPolicy.blockedArtist(mapOf("name:artista" to "Artista"), "a", "Otro"))
    }
    @Test fun duplicateRecordingCreditsAreOrderIndependent() {
        assertEquals(RecommendationRejectionPolicy.songKey("Canción", listOf("A","B")),
            RecommendationRejectionPolicy.songKey("cancion", listOf("B","A","A")))
    }
    @Test fun distinctSongOrArtistDoesNotCollide() {
        val key = RecommendationRejectionPolicy.songKey("Tema", listOf("A"))
        assertNotEquals(key, RecommendationRejectionPolicy.songKey("Tema en vivo", listOf("A")))
        assertNotEquals(key, RecommendationRejectionPolicy.songKey("Tema", listOf("B")))
        assertNull(RecommendationRejectionPolicy.songKey("Tema", emptyList()))
    }
    @Test fun blankArtistCannotBlockOtherArtists() {
        assertNull(RecommendationRejectionPolicy.artistKey(null, " "))
        assertFalse(RecommendationRejectionPolicy.blockedArtist(mapOf("name:a" to "A"), null, ""))
    }
}
