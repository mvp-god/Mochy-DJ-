package com.mochyy.mochymusic.viewmodels
import org.junit.Assert.*
import org.junit.Test
class MornyeSearchPolicyTest {
    @Test fun shortWordsAreExact() { assertNull(MornyeSearchPolicy.distance("one","oen")) }
    @Test fun adjacentSwap() { assertEquals(1,MornyeSearchPolicy.distance("hotlien","hotline")) }
    @Test fun insertion() { assertEquals(1,MornyeSearchPolicy.distance("dance","dancce")) }
    @Test fun longWordBudget() { assertEquals(2,MornyeSearchPolicy.distance("abcdefgh","abxdefyh")) }
    @Test fun repairTitleWithExactCredit() { assertEquals("hotline bling drake",MornyeSearchPolicy.repair("hotlien bling drake","Hotline Bling",listOf("Drake"))) }
    @Test fun unrelatedArtistRejected() { assertNull(MornyeSearchPolicy.repair("hotlien bling drake","Hotline Bling",listOf("Another Artist"))) }
    @Test fun alternateVersionRejected() { assertNull(MornyeSearchPolicy.repair("hotlien bling drake","Hotline Bling Remix",listOf("Drake"))) }
    @Test fun exactDoesNotRewrite() { assertNull(MornyeSearchPolicy.repair("one dance drake","One Dance",listOf("Drake"))) }
}
