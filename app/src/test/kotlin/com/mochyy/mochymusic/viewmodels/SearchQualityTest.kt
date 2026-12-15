package com.mochyy.mochymusic.viewmodels

import org.junit.Assert.*
import org.junit.Test

class SearchQualityTest {
    @Test fun nativeLyricMatchesWithNoTitleOverlapAreNotLost() {
        val a = com.mochyy.mochymusic.module.catalog.SongItem("a","A song",listOf(com.mochyy.mochymusic.module.catalog.CatalogArtistRef("Artist")),thumbnail="",musicVideoType="MUSIC_VIDEO_TYPE_ATV")
        val b = a.copy(id="b",title="Another recording")
        assertEquals(setOf("a","b"),CatalogSearchQuality.music("a remembered phrase",listOf(a,b)).map { it.id }.toSet())
    }
    @Test fun exactShelfDedupDoesNotRemoveNativeResults() {
        val first = com.mochyy.mochymusic.module.catalog.SongItem(
            id = "a", title = "Mía", artists = listOf(com.mochyy.mochymusic.module.catalog.CatalogArtistRef("Eddie Santiago")),
            duration = 240, thumbnail = "", musicVideoType = "MUSIC_VIDEO_TYPE_ATV"
        )
        val second = first.copy(id = "b")
        assertEquals(1, CatalogSearchQuality.exactMatches("mia eddie santiago", listOf(first, second)).size)
        assertEquals(2, CatalogSearchQuality.music("mia eddie santiago", listOf(first, second)).size)
    }
    @Test fun officialCreditBeatsUploaderTitle() {
        val official = SearchQuality.score("one dance drake", "One Dance (con Kyla)", listOf("Drake"), true, false, true)
        val upload = SearchQuality.score("one dance drake", "One Dance-Drake", listOf("Chris Obando"), false, true)
        assertTrue(official > upload)
    }
    @Test fun actualSongBeatsUnrelatedArtistTracks() {
        val official = SearchQuality.score("one dance drake", "One Dance", listOf("Drake","Wizkid","Kyla"), true, false)
        val unrelated = SearchQuality.score("one dance drake", "Shut It Down", listOf("Drake"), true, false)
        assertTrue(official > unrelated)
        assertFalse(SearchQuality.matchesAll("one dance drake", "Shut It Down", listOf("Drake")))
    }
    @Test fun artistCreditIsNotInUploaderTitle() {
        assertEquals(0, SearchQuality.creditHits("one dance drake", listOf("Dymnd")))
        assertEquals(1, SearchQuality.creditHits("one dance drake", listOf("Drake")))
    }
    @Test fun noChristmasSuggestions() {
        assertFalse(SearchQuality.matchesAll("noches junior h", "All I Want for Christmas Is You", listOf("Mariah Carey"), true))
        assertFalse(SearchQuality.matchesAll("noches junior h", "Navidad Sin Ti", listOf("Los Bukis"), true))
        assertFalse(SearchQuality.matchesAll("noches junior h", "Por Las Noches", listOf("Peso Pluma"), true))
        assertTrue(SearchQuality.matchesAll("noches junior h", "LAS NOCHES", listOf("Junior H"), true))
    }
    @Test fun partialLastWordWorks() {
        assertTrue(SearchQuality.matchesAll("one dan", "One Dance", listOf("Drake"), true))
        assertFalse(SearchQuality.matchesAll("one dan", "One Dance", listOf("Drake")))
        assertFalse(SearchQuality.matchesAll("on drake", "One Dance", listOf("Drake"), true))
    }
    @Test fun accentsAndOrder() {
        assertTrue(SearchQuality.matchesAll("beyonce halo", "Halo", listOf("Beyoncé")))
        assertTrue(SearchQuality.matchesAll("drake one dance", "One Dance (feat. Kyla)", listOf("Drake")))
    }
    @Test fun alternateVersionRequiresIntent() {
        assertTrue(SearchQuality.alternate("One Dance (Nightcore)", "one dance drake"))
        assertTrue(SearchQuality.alternate("One Dance - Slowed + Reverb", "one dance drake"))
        assertFalse(SearchQuality.alternate("One Dance (Nightcore)", "one dance nightcore"))
    }
    @Test fun musicRejectsVideosAndUnrequestedCovers() {
        assertFalse(SearchQuality.musicEligible("One Dance (Official Video)", "one dance", false))
        assertFalse(SearchQuality.musicEligible("One Dance", "one dance", true))
        assertFalse(SearchQuality.musicEligible("One Dance (Cover)", "one dance", false))
        assertTrue(SearchQuality.musicEligible("One Dance (Cover)", "one dance cover", false))
    }
    @Test fun titleOnlyExactMayBeStrong() {
        assertTrue(SearchQuality.strong("one dance", "One Dance", listOf("Drake"), true))
        assertFalse(SearchQuality.strong("one dance", "One Dance", listOf("Uploader"), false))
    }
    @Test fun multiwordQueryNeedsAllTermsForStrongMatch() {
        assertTrue(SearchQuality.strong("one dance drake", "One Dance (con Kyla)", listOf("Drake"), true))
        assertFalse(SearchQuality.strong("one dance drake", "One Dance", listOf("Other Artist"), true))
    }
    @Test fun unknownAndUnrelatedDoNotBecomeVerified() {
        assertFalse(SearchQuality.strong("one dance drake", "One Dance-Drake", listOf("Uploader"), false))
        assertEquals(0, SearchQuality.score("one dance drake", "Navidad Sin Ti", listOf("Los Bukis"), true, false))
    }
    @Test fun compoundQueryRequiresWholeArtistCredit() {
        assertTrue(SearchQuality.exactPair("one dance drake", "One Dance", listOf("Drake", "Wizkid", "Kyla")))
        assertTrue(SearchQuality.exactPair("drake one dance", "One Dance (con Kyla)", listOf("Drake")))
        assertFalse(SearchQuality.credible("one dance drake", "Only One Dance", listOf("Lil Drake Savage")))
        assertFalse(SearchQuality.credible("one dance drake", "One Dance", listOf("Cletus Eazy Drake and the Fire Trap")))
        assertFalse(SearchQuality.strong("one dance drake", "Only One Dance", listOf("Lil Drake Savage"), true))
    }
    @Test fun canonicalRetryOnlyUsesWholeCredit() {
        assertEquals("drake one dance", SearchQuality.recoveryQuery("one dance drake", "One Dance (con Kyla)", listOf("Drake")))
        assertNull(SearchQuality.recoveryQuery("one dance drake", "Only One Dance", listOf("Lil Drake Savage")))
        assertTrue(SearchQuality.exactPair("come with me artist", "Come With Me", listOf("Artist")))
    }
    @Test fun typoWithWholeArtistCreditIsRecoverable() {
        assertTrue(SearchQuality.strong("linkin park un the end", "In the End", listOf("Linkin Park"), true))
        assertFalse(SearchQuality.strong("linkin park un the end", "Waiting for the End", listOf("Linkin Park"), true))
    }
    @Test fun liveInTexasIsNotDefaultMusic() {
        assertFalse(SearchQuality.musicEligible("In the End (Live In Texas)", "linkin park in the end", false))
        assertTrue(SearchQuality.musicEligible("In the End (Live In Texas)", "linkin park in the end live in texas", false))
    }
    @Test fun incompleteArtistWithSpellingVariation() {
        assertTrue(SearchQuality.partialPair("mia eddy", "Mía", listOf("Eddie Santiago")))
        assertTrue(SearchQuality.credible("mia eddy", "Mía", listOf("Eddie Santiago")))
        assertEquals("eddie santiago mia", SearchQuality.canonicalHint("mia eddy", "Mía", listOf("Eddie Santiago")))
        assertFalse(SearchQuality.partialPair("one dance drake", "One Dance", listOf("Lil Drake Savage")))
        assertFalse(SearchQuality.partialPair("mia eddy", "Mía", listOf("Galy Galiano")))
    }
    @Test fun fallbackDoesNotRequireExistingCandidate() {
        assertEquals("eddy mia", SearchQuality.alternateNativeQuery("mia eddy"))
        assertNull(SearchQuality.alternateNativeQuery("mia"))
    }
    @Test fun musicKeepsNativeAudioWhenStrictMatchFails() {
        val song = com.mochyy.mochymusic.module.catalog.SongItem(
            id = "test", title = "Mía", artists = listOf(com.mochyy.mochymusic.module.catalog.CatalogArtistRef("Eddie Santiago")),
            thumbnail = "", musicVideoType = "MUSIC_VIDEO_TYPE_ATV"
        )
        assertEquals(listOf(song), CatalogSearchQuality.music("mia eddy", listOf(song)))
        assertEquals(listOf(song), CatalogSearchQuality.music("mia typo", listOf(song)))
        assertTrue(CatalogSearchQuality.music("mia", listOf(song.copy(musicVideoType = "MUSIC_VIDEO_TYPE_OMV"))).isEmpty())
    }
    @Test fun requestedRemixIsNotPenalizedAsUnrequested() {
        assertFalse(SearchQuality.alternate("Tema (Remix)", "tema remix"))
        assertTrue(SearchQuality.alternate("Tema (Remix)", "tema"))
        assertFalse(SearchQuality.alternate("Live Forever", "live forever"))
    }
}
