package com.mochyy.mochymusic.utils

import org.junit.Assert.*
import org.junit.Test
import com.mochyy.mochymusic.playback.dj.*

class MusicKnowledgeTest {
    @Test fun commonGenresInSpanish() {
        assertEquals("Música latina, Pop latino, Electrónica", MusicKnowledge.genreList(listOf("Latin","Latin Pop","Electronic")))
    }
    @Test fun originalNamesRemainUnchanged() {
        val s = MusicKnowledge.summary("House of Pleasure","2010",listOf("Latin"),listOf("John Smith"),null,"My Label")!!
        assertTrue(s.contains("House of Pleasure")); assertTrue(s.contains("John Smith")); assertTrue(s.contains("My Label"))
    }
    @Test fun rejectsMalformedFields() {
        assertNull(MusicKnowledge.clean("https://example.org")); assertNull(MusicKnowledge.clean("<html>")); assertNull(MusicKnowledge.clean("{data}"))
    }
    @Test fun completeDateInSpanish() {
        assertEquals("5 de mayo de 2010",MusicKnowledge.date("2010-05-05"))
        assertEquals("mayo de 2010",MusicKnowledge.date("2010-05"))
    }
    @Test fun invalidDatesDoNotCreateFacts() {
        assertNull(MusicKnowledge.date("2010-02-31")); assertNull(MusicKnowledge.date("unknown"))
        assertNull(MusicKnowledge.summary(null,null,null,null,null,null))
    }
    @Test fun deduplicatesGenresAndLimitsList() {
        assertEquals("Reguetón, Pop, Rock",MusicKnowledge.genreList(listOf("Reggaeton","reguetón","pop","rock","jazz")))
    }
    @Test fun cacheExpiresAndEvictsOldest() {
        val c=BoundedKnowledgeCache<String,String>(2,100L)
        c.put("a","A",0); c.put("b","B",1)
        assertEquals("A",c.get("a",2))
        c.put("c","C",3)
        assertNull(c.get("b",4)); assertEquals(2,c.size())
        assertNull(c.get("a",100)); c.clear(); assertEquals(0,c.size())
    }
    @Test fun noTranslationOfUnrecognizedProperGenre() {
        assertEquals("Chicha",MusicKnowledge.genre("Chicha"))
    }
    @Test fun fmUsesPreciseDateAndOriginalSource() {
        val x=FmContextSnapshot("id","Tema","Artista",year=FmValue("2010","Musixmatch"),releaseDate=FmValue("2010-05-05","Musixmatch"))
        val f=FmContextEngine().select(x,setOf(FmContextKind.TRACK))!!
        assertTrue(f.text.contains("5 de mayo de 2010")); assertEquals("Musixmatch",f.source)
    }
    @Test fun fmDoesNotMixConflictingSourceDates() {
        val x=FmContextSnapshot("id","Tema","Artista",year=FmValue("2010","Musixmatch"),releaseDate=FmValue("2011-05-05","Wikipedia"))
        val f=FmContextEngine().select(x,setOf(FmContextKind.TRACK))!!
        assertTrue(f.text.contains("2010")); assertFalse(f.text.contains("2011"))
    }
}
