package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmMilestoneStageTest {
    @Test fun linkRequiresExactWikidataHostAndItem() {
        assertEquals("Q123",FmArtistMilestones.linkedId("https://www.wikidata.org/wiki/Q123"))
        assertNull(FmArtistMilestones.linkedId("https://wikidata.org.evil.example/wiki/Q123"))
        assertNull(FmArtistMilestones.linkedId("https://www.wikidata.org/wiki/Q123?x=y"))
    }
    @Test fun rejectImpreciseOrFutureCareerDate() {
        assertEquals(2000,FmArtistMilestones.year("+2000-00-00T00:00:00Z",9,2026))
        assertNull(FmArtistMilestones.year("+2000-00-00T00:00:00Z",8,2026))
        assertNull(FmArtistMilestones.year("+2099-00-00T00:00:00Z",9,2026))
    }
    @Test fun onlySupportedPublicMilestones() {
        assertTrue(FmArtistMilestones.validKind("wd:award:Q12"))
        assertFalse(FmArtistMilestones.validKind("wd:private-address:Q12"))
        assertNull(FmArtistMilestones.text("Artista","wd:unknown:Q12","Dato"))
        assertTrue(FmArtistMilestones.text("Artista","wd:work:Q12","Disco")!!.contains("Wikidata"))
    }
    @Test fun confirmedSongCanStayReadyFromAnEarlyQueueConfirmation() {
        val stage = FmCachedStage(keepUntilCleared = true)
        val clip = byteArrayOf(1, 2, 3, 4)
        stage.put("early-confirmed-song", clip, 5_000L)
        assertNull(stage.take("another-song", 120_000L))
        assertArrayEquals(clip, stage.take("early-confirmed-song", 240_000L))
        assertNull(stage.take("early-confirmed-song", 240_001L))
    }
    @Test fun exactKeyAndOneTimeUse() {
        val stage=FmCachedStage()
        stage.put("a",byteArrayOf(1,2,3,4),100)
        assertArrayEquals(byteArrayOf(1,2,3,4),stage.take("a",200))
        assertNull(stage.take("a",201))
        stage.put("a",byteArrayOf(1,2,3,4),100)
        assertNull(stage.take("other",200))
        // A periodic message with another identity cannot evict a reserved song.
        assertArrayEquals(byteArrayOf(1,2,3,4),stage.take("a",201))
        assertNull(stage.take("a",202))
    }
    @Test fun stageExpiryAndSizeLimit() {
        val s=FmCachedStage()
        s.put("a",byteArrayOf(1,2,3,4),100)
        assertNull(s.take("a",90101))
        s.put("a",ByteArray(FmCachedStage.MaxBytes+1),100)
        assertNull(s.take("a",101))
    }

    @Test fun confirmedVoicePreservesExplicitDataSaverOfflineAndCloudPreferences() {
        assertTrue(FmSessionSyncPolicy.mayStageCloudVoice("auto", true, true, false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudVoice("collect", true, true, false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudVoice("offline", false, true, false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudVoice("auto", false, true, false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudVoice("auto", true, false, false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudVoice("auto", true, true, true))
    }

    @Test fun staleCompletionCannotReplaceNewReservationOrSurviveClear() {
        val stage=FmCachedStage()
        val old=stage.begin()
        val next=stage.begin()
        stage.put("b",byteArrayOf(2,2,2,2),100,cloud=true,token=next)
        stage.put("old",byteArrayOf(1,1,1,1),101,cloud=true,token=old)
        assertNull(stage.takeClip("old",200))
        assertEquals(true,stage.takeClip("b",200)?.cloud)
        val cleared=stage.begin()
        stage.clear()
        stage.put("c",byteArrayOf(3,3,3,3),100,token=cleared)
        assertNull(stage.takeClip("c",200))
    }

    @Test fun awardStoryUsesDocumentedYearAndWork() {
        assertEquals("En 2005, Artista recibió Premio por la obra Disco, según Wikidata.",
            FmArtistMilestones.awardText("Artista","Premio",2005,"Disco"))
    }
    @Test fun awardWithoutQualifiersRemainsFactual() {
        assertEquals("Entre los reconocimientos de Artista, Wikidata registra Premio.",
            FmArtistMilestones.awardText("Artista","Premio",null,null))
    }
    @Test fun ambiguousAwardEpisodesAreNotCombined() {
        val a=FmArtistMilestones.AwardDetail(2005,"Q12")
        val b=FmArtistMilestones.AwardDetail(2006,"Q13")
        assertEquals(a,FmArtistMilestones.unambiguousAward(listOf(a,a)))
        assertEquals(FmArtistMilestones.AwardDetail(null,null),FmArtistMilestones.unambiguousAward(listOf(a,b)))
    }
    @Test fun sourceTextCannotInjectExpressiveTags() {
        assertNull(FmArtistMilestones.awardText("Artista","[whisper] Premio",2005,"Disco"))
        assertNull(FmArtistMilestones.text("Artista","wd:work:Q12","[shout] Disco"))
    }
}
