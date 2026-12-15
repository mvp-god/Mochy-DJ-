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
    @Test fun stageOnlyNearTransitionWithOptionalBudget() {
        assertTrue(FmCachedStage.mayStage(true,true,60000,true))
        assertFalse(FmCachedStage.mayStage(false,true,1000,true))
        assertFalse(FmCachedStage.mayStage(true,false,1000,true))
        assertFalse(FmCachedStage.mayStage(true,true,60001,true))
        assertFalse(FmCachedStage.mayStage(true,true,1000,false))
    }
    @Test fun exactKeyAndOneTimeUse() {
        val stage=FmCachedStage()
        stage.put("a",byteArrayOf(1,2,3,4),100)
        assertArrayEquals(byteArrayOf(1,2,3,4),stage.take("a",200))
        assertNull(stage.take("a",201))
        stage.put("a",byteArrayOf(1,2,3,4),100)
        assertNull(stage.take("other",200)); assertNull(stage.take("a",201))
    }
    @Test fun stageExpiryAndSizeLimit() {
        val s=FmCachedStage()
        s.put("a",byteArrayOf(1,2,3,4),100)
        assertNull(s.take("a",90101))
        s.put("a",ByteArray(FmCachedStage.MaxBytes+1),100)
        assertNull(s.take("a",101))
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
