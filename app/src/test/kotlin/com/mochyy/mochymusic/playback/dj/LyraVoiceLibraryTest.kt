package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LyraVoiceLibraryTest {
    @Test fun sameSongScopeIncludesRecordingVoiceAndModel() {
        val subject = LyraVoiceLibrary.songSubject("id","Sol","Río")!!
        val a = LyraVoiceLibrary.scope("m","v","original",subject)
        assertNotEquals(a,LyraVoiceLibrary.scope("m","v2","original",subject))
        assertNotEquals(a,LyraVoiceLibrary.scope("m2","v","original",subject))
        assertNotEquals(a,LyraVoiceLibrary.scope("m","v","original",LyraVoiceLibrary.songSubject("id2","Sol","Río")!!))
        assertNotEquals(a,LyraVoiceLibrary.scope("m","v","original",LyraVoiceLibrary.songSubject("id","Luna","Río")!!))
        assertNull(LyraVoiceLibrary.songSubject(null,"Sol","Río"))
    }
    @Test fun legacyCandidatesAreOrderedUniqueAndBounded() {
        assertEquals(listOf("A","B","C"),LyraVoiceLibrary.candidates("A",listOf("B","A","C","")))
        assertEquals(240,LyraVoiceLibrary.candidates("original",(1..350).map { "Line $it" }).size)
    }
    @Test fun genericPhrasesAreCompleteAndIndependentOfTrack() {
        val all = FmPersonality.values().flatMap { LyraVoiceLibrary.generic(it.id) }
        assertEquals(12,all.distinct().size)
        assertTrue(all.all { it.endsWith(".") || it.endsWith("!") })
        assertFalse(all.any { "Sol" in it || "{artist}" in it || "{clock}" in it })
    }
    @Test fun offlineLibraryNeverFallsBackWithoutPermissionIncludingDynamicData() {
        assertFalse(LyraVoiceLibrary.localAllowed("offline",false,false))
        assertTrue(LyraVoiceLibrary.localAllowed("offline",true,false))
        assertFalse(LyraVoiceLibrary.localAllowed("offline",false,true))
        assertFalse(LyraVoiceLibrary.localAllowed("auto",false,false))
        assertFalse(LyraVoiceLibrary.localAllowed("collect",false,true))
    }
    @Test fun metadataSurvivesRestartWithoutChangingAudioKey() {
        val dir = Files.createTempDirectory("lyra-index").toFile()
        try {
            val key = FishCachePolicy.key("model","voice","Suena Sol.")
            val scope = LyraVoiceLibrary.scope("model","voice","original","id")
            LyraVoiceIndex(dir).remember(key,scope,"Suena Sol.")
            val restored = LyraVoiceIndex(dir)
            assertEquals("Suena Sol.",restored.matches(scope).single().text)
            assertEquals(key,restored.matches(scope).single().key)
        } finally { dir.deleteRecursively() }
    }
    @Test fun incompatibleScopeCannotRecallOtherSong() {
        val dir = Files.createTempDirectory("lyra-index").toFile()
        try {
            val i = LyraVoiceIndex(dir)
            val scope = LyraVoiceLibrary.scope("model","voice","original","song-a")
            i.remember(FishCachePolicy.key("model","voice","A"),scope,"A")
            assertTrue(i.matches(LyraVoiceLibrary.scope("model","voice","original","song-b")).isEmpty())
            assertTrue(i.matches(LyraVoiceLibrary.scope("model","other","original","song-a")).isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun evictionAndClearRemoveMetadata() {
        val dir = Files.createTempDirectory("lyra-index").toFile()
        try {
            val i = LyraVoiceIndex(dir)
            val scope = LyraVoiceLibrary.scope("model","voice","original","song-a")
            val key = FishCachePolicy.key("model","voice","A")
            i.remember(key,scope,"A")
            i.retain { false }
            assertTrue(LyraVoiceIndex(dir).matches(scope).isEmpty())
            i.remember(key,scope,"A")
            i.clear()
            assertTrue(LyraVoiceIndex(dir).matches(scope).isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun existingHashAlgorithmAndMissingMetadataRemainCompatible() {
        val dir = Files.createTempDirectory("lyra-index").toFile()
        try {
            val key = FishCachePolicy.key("model","voice","A")
            assertEquals(64,key.length)
            assertTrue(LyraVoiceIndex(dir).matches(key).isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun preparedSessionCanReplaceTranscriptBeforeSpeaking() {
        val session = LyraSession()
        val id = session.open("Sol","Río")
        session.advance(id,LyraSessionStage.VOICE,"Original","Wiki")
        session.advance(id,LyraSessionStage.READY)
        session.updateReadySpeech(id,"Suena Sol.","")
        assertEquals("Suena Sol.",session.state.value?.script)
        assertEquals("",session.state.value?.source)
        session.advance(id,LyraSessionStage.SPEAKING)
        session.updateReadySpeech(id,"Otra","")
        assertEquals("Suena Sol.",session.state.value?.script)
    }
}
