package com.mochyy.mochymusic.catalog

import org.junit.Assert.*
import org.junit.Test

/** Synthetic durations and ISRCs: not assertions about live catalog data. */
class MusicIdentityTest {
    private val a = RecordingIdentity("One Dance", listOf("Drake", "Wizkid", "Kyla"), 174, "USAAA1600001", "Views")
    private val b = RecordingIdentity("In the End", listOf("Linkin Park"), 216, album = "Hybrid Theory")
    private val c = RecordingIdentity("Mía", listOf("Eddie Santiago"), 240)
    @Test fun sameRecording() = assertTrue(MusicIdentity.same(a,a.copy(seconds=175)))
    @Test fun featureAnnotation() = assertTrue(MusicIdentity.same(a,a.copy(title="One Dance (feat. Kyla)")))
    @Test fun isrcWithPartialCredits() = assertTrue(MusicIdentity.same(a,a.copy(artists=listOf("Drake"))))
    @Test fun accent() = assertTrue(MusicIdentity.same(c,c.copy(title="Mia")))
    @Test fun videoTitleIdentityOnly() = assertTrue(MusicIdentity.same(b,b.copy(title="In the End (Official Video)")))
    @Test fun reorderedCredits() = assertTrue(MusicIdentity.same(a,a.copy(artists=a.artists.reversed())))
    @Test fun unrelatedArtist() = assertFalse(MusicIdentity.same(a,a.copy(artists=listOf("Lil Drake Savage"))))
    @Test fun remix() = assertFalse(MusicIdentity.same(a,a.copy(title="One Dance (Remix)")))
    @Test fun liveTitle() = assertFalse(MusicIdentity.same(b,b.copy(title="In the End (Live in Texas)")))
    @Test fun liveAlbum() = assertFalse(MusicIdentity.same(b,b.copy(album="Live in Texas")))
    @Test fun conflictingIsrc() = assertFalse(MusicIdentity.same(a,a.copy(isrc="USAAA1600002")))
    @Test fun preview() = assertFalse(MusicIdentity.same(a,a.copy(seconds=30)))
    @Test fun missingDuration() = assertFalse(MusicIdentity.same(a,a.copy(seconds=null)))
    @Test fun wrongSinger() = assertFalse(MusicIdentity.same(c,c.copy(artists=listOf("Galy Galiano"))))
    @Test fun partialCreditsWithoutIsrc() = assertFalse(MusicIdentity.same(a.copy(isrc=null),a.copy(isrc=null,artists=listOf("Drake"))))
    @Test fun differentDuration() = assertFalse(MusicIdentity.same(b,b.copy(seconds=225)))
}
