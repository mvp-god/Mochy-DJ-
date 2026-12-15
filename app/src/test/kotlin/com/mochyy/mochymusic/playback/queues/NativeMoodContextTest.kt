package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class NativeMoodContextTest {
    private fun track(id:String, artist:String)=NativeMoodContext.Track(id,listOf(artist))
    @Test fun seedChangeClearsSelection() {
        assertFalse(NativeMoodContext.selectedForSeed("old","new","yt","yt"))
        assertFalse(NativeMoodContext.selectedForSeed("new","new","yt","other"))
        assertTrue(NativeMoodContext.selectedForSeed("new","new","yt","yt"))
    }
    @Test fun popularityLabels() { assertTrue(NativeMoodContext.popular("Populares")); assertTrue(NativeMoodContext.popular("Popular")); assertFalse(NativeMoodContext.popular("Todo")) }
    @Test fun nativeRelatedBeforeSeedAndUnknown() {
        val unrelated=track("a","Other")
        val seed=track("b","Emmanuel Cortés")
        val related=track("c","Related")
        val sameRelatedArtist=track("d","Related")
        val rows=listOf(unrelated,seed,sameRelatedArtist,related)
        val evidence=NativeMoodContext.evidence(listOf("Emmanuel Cortes"),listOf(related))
        assertEquals(listOf(related,seed,sameRelatedArtist,unrelated),NativeMoodContext.order(rows,evidence){it})
    }
    @Test fun sparseEvidenceKeepsRecallAndOrder() {
        val rows=listOf(track("a","One"),track("b","Two"))
        assertEquals(rows,NativeMoodContext.order(rows,NativeMoodContext.evidence(emptyList(),emptyList())){it})
    }
    @Test fun artistInteriorTokenNotEnough() {
        val rows=listOf(track("a","Lil Drake"),track("b","Drake"))
        assertEquals(listOf("b","a"),NativeMoodContext.order(rows,NativeMoodContext.evidence(listOf("Drake"),emptyList())){it}.map{it.id})
    }
}
