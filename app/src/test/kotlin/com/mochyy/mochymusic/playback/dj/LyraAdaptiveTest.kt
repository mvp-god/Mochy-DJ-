package com.mochyy.mochymusic.playback.dj
import org.junit.Assert.*
import org.junit.Test
class LyraAdaptiveTest {
    @Test fun bankCounts() { for (p in FmPersonality.values()) for (k in LyraSpeechKind.values()) { val v=LyraVoiceComposer.templates(p,k); assertEquals(100,v.size); assertEquals(100,v.distinct().size) } }
    @Test fun artistMetadata() { assertTrue(LyraVoiceComposer.render("Suena {artist}.","Aventura").contains("Aventura")) }
    @Test fun greetingAndClock() { assertEquals("Buenos días.",LyraVoiceComposer.greeting(9)); assertEquals("Son las 2 y 15.",LyraVoiceComposer.clock(2,15)) }
    @Test fun cacheDefault() { assertEquals(200,LyraCachePolicy.capacity(-1)); assertEquals(200L*LyraCachePolicy.MiB,LyraCachePolicy.budget(200,0,2000L*LyraCachePolicy.MiB)) }
    @Test fun cacheAutoGrowth() { assertEquals(500L*LyraCachePolicy.MiB,LyraCachePolicy.budget(0,190L*LyraCachePolicy.MiB,2000L*LyraCachePolicy.MiB)) }
    @Test fun cacheOfflineNeverCloud() { assertFalse(LyraCachePolicy.cloud("offline",true)); assertTrue(LyraCachePolicy.reuse("collect",false)); assertFalse(LyraCachePolicy.reuse("collect",true)) }
    @Test fun reserveFreeSpace() { assertEquals(10L*LyraCachePolicy.MiB,LyraCachePolicy.budget(200,10L*LyraCachePolicy.MiB,0)) }
}
