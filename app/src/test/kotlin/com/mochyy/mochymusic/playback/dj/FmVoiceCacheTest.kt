package com.mochyy.mochymusic.playback.dj
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FmVoiceCacheTest {
    @Test fun exactTextAndVoiceIdentity() {
        val k = FishCachePolicy.key("m","v","texto")
        assertEquals(64,k.length)
        assertEquals(k,FishCachePolicy.key("m","v","texto"))
        assertNotEquals(k,FishCachePolicy.key("m2","v","texto"))
        assertNotEquals(k,FishCachePolicy.key("m","v2","texto"))
        assertNotEquals(k,FishCachePolicy.key("m","v","otro"))
    }
    @Test fun offlineAndCooldown() {
        assertFalse(FishCachePolicy.cloudAllowed(true,1000,0))
        assertFalse(FishCachePolicy.cloudAllowed(false,1000,2000))
        assertTrue(FishCachePolicy.cloudAllowed(false,2000,2000))
    }
    @Test fun retryAfterAndQuota() {
        assertEquals(120000L,FishCachePolicy.retryMs(429,"120",0))
        assertEquals(60000L,FishCachePolicy.retryMs(429,null,0))
        assertEquals(300000L,FishCachePolicy.retryMs(402,null,0))
        assertEquals(30000L,FishCachePolicy.retryMs(503,null,0))
    }
    @Test fun leastRecentlyUsed() {
        val entries=listOf(Triple("a",5L,1L),Triple("b",5L,2L),Triple("c",5L,3L))
        assertEquals(listOf("a"),FishCachePolicy.evictions(entries,10,3))
        assertEquals(listOf("a","b"),FishCachePolicy.evictions(entries,100,1))
    }
    @Test fun reusableParts() {
        assertEquals(listOf("intro","tema"),FishCachePolicy.parts("todo","intro","tema"))
        assertEquals(listOf("todo"),FishCachePolicy.parts("todo",null,"tema"))
    }
    @Test fun rejectsInvalidAudio() {
        val file=File.createTempFile("bad-audio",".mp3")
        try { file.writeText("{error}"); assertFalse(FishCachePolicy.valid(file)) } finally { file.delete() }
    }
    @Test fun cachedCopySurvivesClearAndReload() {
        val dir=java.nio.file.Files.createTempDirectory("fish-test").toFile()
        val src=File(dir,"source.mp3")
        val stored=File(dir,"store")
        val key=FishCachePolicy.key("m","v","hola")
        try {
            src.writeBytes(byteArrayOf(73,68,51,4,0,0,0,0,0,1,1,2,3,4))
            FishVoiceCache(stored).put(key,src)
            val fresh=FishVoiceCache(stored)
            assertEquals(1,fresh.stats().first)
            val copy=fresh.hit(key,dir)!!
            fresh.clear()
            assertTrue(copy.exists())
            assertNull(fresh.hit(key,dir))
            assertArrayEquals(src.readBytes(),copy.readBytes())
        } finally { dir.deleteRecursively() }
    }
    @Test fun corruptCacheIsNotReused() {
        val dir=java.nio.file.Files.createTempDirectory("fish-corrupt").toFile()
        val key=FishCachePolicy.key("m","v","hola")
        try { File(dir,"$key.mp3").writeText("invalid"); assertNull(FishVoiceCache(dir).hit(key,dir)) }
        finally { dir.deleteRecursively() }
    }
    @Test fun optimizedHashPreservesExistingCacheKeys() {
        val model = "s1"
        val voice = "voice"
        val text = "¡Hola, canción!"
        val legacy = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("fish|" + model + "|" + voice + "|" + text).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals(legacy, FishCachePolicy.key(model, voice, text))
    }
    @Test fun noEvictionsWithinBudgetAndDeterministicTies() {
        val entries = listOf(Triple("b", 5L, 1L), Triple("a", 5L, 1L))
        assertTrue(FishCachePolicy.evictions(entries, 10, 2).isEmpty())
        assertEquals(listOf("a"), FishCachePolicy.evictions(entries, 5, 2))
    }
}
