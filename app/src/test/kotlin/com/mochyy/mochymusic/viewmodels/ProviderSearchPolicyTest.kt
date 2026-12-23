package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.module.IntegrationTrack
import com.mochyy.mochymusic.module.ExperimentalAudioSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderSearchPolicyTest {
    private fun track(title:String="One Dance",artist:String="Drake",id:String="1") =
        IntegrationTrack(id=id,title=title,artist=artist)
    @Test fun titleOnlyIsAccepted() { assertTrue(ProviderSearchPolicy.accepts("hotline bling",track("Hotline Bling"))) }
    @Test fun fullCreditIsAccepted() { assertTrue(ProviderSearchPolicy.accepts("one dance drake",track(artist="Drake, Wizkid, Kyla"))) }
    @Test fun artistFirstIsAccepted() { assertTrue(ProviderSearchPolicy.accepts("drake one dance",track())) }
    @Test fun unrelatedCreditIsRejected() { assertFalse(ProviderSearchPolicy.accepts("one dance drake",track(artist="Other Artist"))) }
    @Test fun remixNotSubstituted() { assertFalse(ProviderSearchPolicy.accepts("hotline bling",track("Hotline Bling Remix"))) }
    @Test fun repeatedProviderIdsDeduplicate() {
        assertEquals(1,ProviderSearchPolicy.rank("one dance",listOf("a" to track(),"a" to track())).size)
    }
    @Test fun sourcesRemainDistinct() {
        assertEquals(2,ProviderSearchPolicy.rank("one dance",listOf("a" to track(),"b" to track())).size)
    }
    @Test fun federationHasRealResultsWhenOneProviderFails() = runBlocking {
        val result=ProviderSearchPolicy.search("one dance",listOf("a","b","c")) { source,_ ->
            if(source=="a") throw IllegalStateException("offline")
            if(source=="c") error("third provider should not be called")
            listOf(track())
        }
        assertEquals(listOf("b"),result.map { it.first })
    }
    @Test fun onlyConnectedPersonalLibraryCanPlayDirectly() {
        assertTrue(ProviderSearchPolicy.directPersonalLibrary("navidrome","1",true,true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("navidrome","1",false,true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("navidrome","1",true,false))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("navidrome",null,true,true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("spotify","1",true,true))
    }
    @Test fun experimentalDirectPlaybackOnlyForExactConfiguredIds() {
        assertTrue(ProviderSearchPolicy.directPersonalLibrary("jamendo", "123", true, true))
        assertTrue(ProviderSearchPolicy.directPersonalLibrary("audius", "mWB22", true, true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("audius", "mWB22", false, true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("jamendo", "123", true, false))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("jamendo", "other", true, true))
        assertFalse(ProviderSearchPolicy.directPersonalLibrary("audius", "../x", true, true))
    }

    @Test fun experimentalIdentityNeverAcceptsAnotherSourceOrMalformedId() {
        assertEquals("123", ExperimentalAudioSources.trackId("jamendo", "svc:jamendo:123"))
        assertEquals("mWB22", ExperimentalAudioSources.trackId("audius", "svc:audius:mWB22"))
        assertNull(ExperimentalAudioSources.trackId("audius", "svc:jamendo:123"))
        assertNull(ExperimentalAudioSources.trackId("jamendo", "svc:jamendo:../x"))
        assertTrue(ExperimentalAudioSources.isMediaId("svc:jamendo:../x"))
        assertFalse(ExperimentalAudioSources.isMediaId("svc:navidrome:123"))
        assertFalse(ExperimentalAudioSources.isMediaId("youtube"))
    }

    @Test fun onlyExperimentalStreamsBypassPersistentAudioCaches() {
        assertTrue(ExperimentalAudioSources.isStreamCacheKey("module|jamendo|svc:jamendo:123"))
        assertTrue(ExperimentalAudioSources.isStreamCacheKey("module|audius|svc:audius:mWB22"))
        assertFalse(ExperimentalAudioSources.isStreamCacheKey("module|navidrome|svc:navidrome:12"))
        assertFalse(ExperimentalAudioSources.isStreamCacheKey("module|youtube|123"))
        assertFalse(ExperimentalAudioSources.isStreamCacheKey(null))
    }
}
