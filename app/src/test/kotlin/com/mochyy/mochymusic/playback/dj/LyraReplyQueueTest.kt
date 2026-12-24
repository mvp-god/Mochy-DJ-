package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class LyraReplyQueueTest {
    @Test fun deduplicatesPendingAndJustSpokenReplies() {
        val q = LyraReplyQueue()
        assertTrue(q.offer("Respuesta", 0))
        assertFalse(q.offer(" Respuesta ", 1))
        q.complete(q.next(1)!!, 1)
        assertFalse(q.offer("Respuesta", 1000))
        assertTrue(q.offer("Respuesta", 3000))
    }
    @Test fun cooldownDoesNotSpendAttemptsAndExpiryBoundsQueue() {
        val q = LyraReplyQueue()
        q.offer("Respuesta",0)
        val first = q.next(0)!!
        q.fail(first,0,30_000,false)
        assertNull(q.next(29_999))
        val retry = q.next(30_000)!!
        assertEquals(0, retry.attempts)
        q.fail(retry,30_000,70_000,true)
        assertNull(q.next(70_000))
    }
    @Test fun providerCooldownDoesNotExhaustSongOrGreetingAttempts() {
        val gate = DjAnnouncementGate()
        gate.observe("track")
        gate.failed(0, 30_000)
        gate.deferUntil(60_000)
        gate.deferUntil(90_000)
        assertFalse(gate.canStart(89_999,0))
        assertTrue(gate.canStart(90_000,0))
        assertFalse(gate.exhausted())
        val greeting = FmIntelligence()
        greeting.failGreeting(0,30_000)
        greeting.deferGreetingUntil(60_000)
        greeting.deferGreetingUntil(90_000)
        assertFalse(greeting.greetingDue(true,89_999))
        assertTrue(greeting.greetingDue(true,90_000))
        assertFalse(greeting.greetingExhausted())
    }
    @Test fun canonicalPronunciationPreservesNamesAndAccents() {
        assertEquals("Beyoncé, Rauw Alejandro, 宇多田", LyraVoiceLibrary.normalizeSpeech("  Beyonce\u0301,\nRauw Alejandro, 宇多田 "))
    }
    @Test fun previewCannotLeakOtherVoiceOrModel() {
        val dir = java.nio.file.Files.createTempDirectory("fish-identity").toFile()
        try {
            val clip = java.io.File(dir,"header.tmp")
            // Header-only dummy fixture, intentionally not real/decodable audio.
            clip.writeBytes(byteArrayOf(0x49,0x44,0x33,0,0,0,0,0,0,0,0,0))
            val key = FishCachePolicy.key("m","v","text")
            val cache = FishVoiceCache(dir)
            cache.put(key,clip)
            assertTrue(cache.previewKeys("m","v").isEmpty())
            cache.rememberIdentity(key,"m","v")
            assertEquals(listOf(key), FishVoiceCache(dir).previewKeys("m","v"))
            assertTrue(cache.previewKeys("m","v2").isEmpty())
            assertTrue(cache.previewKeys("m2","v").isEmpty())
            cache.clear()
            assertTrue(cache.previewKeys("m","v").isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun capsPendingAndClearDropsObsoleteRequests() {
        val q = LyraReplyQueue()
        repeat(10) { q.offer("Respuesta $it", it.toLong()) }
        assertEquals("Respuesta 4", q.next(10)!!.text)
        q.clear()
        assertFalse(q.hasPending(10))
    }
}
