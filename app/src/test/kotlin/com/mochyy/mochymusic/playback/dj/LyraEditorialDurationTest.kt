package com.mochyy.mochymusic.playback.dj

import java.io.File
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.5.9 A4: spoken-length targets, long-title minimal presentation, exact-identity Fish Auto cache reuse, and UTF-8 dispatch ledger. */
class LyraEditorialDurationTest {
    private val bank by lazy {
        val suffix = LyraEditorialBank.Asset
        LyraEditorialBank.parse(
            listOf(File("src/main/assets", suffix), File("app/src/main/assets", suffix))
                .first { it.isFile }.readText(Charsets.UTF_8)
        )
    }
    private val charsPerSecond = 15.0
    private fun staticLength(text: String) = LyraEditorialPhrase.Slots.replace(text, "").length

    @Test fun songAndTemporalStaticTextFitsAboutThreeSeconds() {
        // 3.5.10 contextual editorial bank: orientative 5-8s at 15 chars/s with 28 chars metadata
        val durations = bank.phrases
            .filter { it.category == "song" || it.category == "temporal" }
            .map { (staticLength(it.text) + 28) / charsPerSecond }
            .sorted()
        val p95 = durations[(durations.size * 95 / 100).coerceAtMost(durations.lastIndex)]
        val max = durations.last()
        val withinEight = durations.count { it <= 8.0 }.toDouble() / durations.size
        assertTrue("Expected >=95% <= 8.0s, got ${withinEight * 100}%", withinEight >= 0.95)
        assertTrue("Expected p95 <= 8.05s, got $p95", p95 <= 8.05)
        assertTrue("Expected max <= 8.6s, got $max", max <= 8.6)
    }

    @Test fun welcomeIsFiveToSevenSeconds() {
        // 3.5.10 contextual greeting bank: orientative median 5-8s, p95 <= 8.5s, max <= 9.0s
        val durations = bank.phrases
            .filter { it.category == "greeting" }
            .map { it.text.length / charsPerSecond }
            .sorted()
        val median = durations[durations.size / 2]
        val p95 = durations[(durations.size * 95 / 100).coerceAtMost(durations.lastIndex)]
        val max = durations.last()
        assertTrue("Expected greeting median in 5..8s, got $median", median in 5.0..8.0)
        assertTrue("Expected greeting p95 <= 8.5s, got $p95", p95 <= 8.5)
        assertTrue("Expected greeting max <= 9.0s, got $max", max <= 9.0)
    }

    @Test fun songRowsAlternateTitleFirstArtistFirstAndSpontaneous() {
        val songs = bank.phrases.filter { it.category == "song" }
        val titleFirst = songs.count { it.text.startsWith("{canción}") }
        val artistFirst = songs.count { it.text.startsWith("{artista}") }
        val spontaneous = songs.size - titleFirst - artistFirst
        assertTrue(titleFirst > 200 && artistFirst > 200 && spontaneous > 200)
    }

    @Test fun evidenceClaimsAppearOnlyWithTheirEvidence() {
        assertEquals(4800, bank.phrases.map { it.text }.toSet().size)
        val songs = bank.phrases.filter { it.category == "song" || it.category == "temporal" }
        assertTrue(songs.filter { it.text.contains("favorita") }.all { it.requiredEvidence == "favorita_confirmada" })
        assertTrue(songs.filter { it.text.contains("Nueva en esta sesión") }.all { it.requiredEvidence == "nuevo_para_sesion" })
    }

    @Test fun finalTextDurationEstimatorAccountsForMetadataWithoutCountingLeadingFishCue() {
        val plain = "Uy, esta merecía sonar. Noche Azul, de Los Ríos."
        val withCue = "[playful and warm] $plain"
        val ms = LyraFishDispatchPolicy.estimateFinalDurationMs(withCue)
        assertEquals(LyraFishDispatchPolicy.estimateFinalDurationMs(plain), ms)
        assertTrue("Expected ~3-3.5s, got $ms", ms in 2_800L..3_600L)
    }

    @Test fun longTitlesUseNaturalMinimalPresentationWithoutCuttingTitle() {
        val longTitle = "Concierto de Aranjuez para Guitarra y Orquesta: II. Adagio (Grabación en Vivo Remasterizada)"
        val longArtist = "Orquesta Nacional de España y Narciso Yepes"
        assertTrue(LyraFishDispatchPolicy.isLongMetadata(longTitle, longArtist))
        assertFalse(LyraFishDispatchPolicy.isLongMetadata("Sol", "Mar"))

        val v0 = LyraFishDispatchPolicy.minimalLongTitlePresentation(longTitle, longArtist, 0)
        val v1 = LyraFishDispatchPolicy.minimalLongTitlePresentation(longTitle, longArtist, 1)
        val v2 = LyraFishDispatchPolicy.minimalLongTitlePresentation(longTitle, longArtist, 2)
        assertTrue(v0.contains(longTitle) && v0.contains(longArtist))
        assertTrue(v1.startsWith(longArtist))
        assertTrue(v2.startsWith("Ahora,"))
    }

    @Test fun clockSpeaksOnlyHourAndMinutes() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 28, 15, 20, 0)
        }
        val text = LyraFishDispatchPolicy.clockHourAndMinutes(cal)
        assertEquals("Son las 3 y 20.", text)
        assertFalse(text.contains("tarde"))
        assertFalse(text.contains("mañana"))
        assertFalse(text.contains("noche"))
    }

    @Test fun autoModeReusesExactIdentityCacheOnlineAndOffline() {
        assertTrue(LyraFishDispatchPolicy.mayReuseExactIdentityCache("auto", online = true, ignoreCache = false))
        assertTrue(LyraFishDispatchPolicy.mayReuseExactIdentityCache("auto", online = false, ignoreCache = false))
        assertFalse(LyraFishDispatchPolicy.mayReuseExactIdentityCache("auto", online = true, ignoreCache = true))
        assertFalse(LyraFishDispatchPolicy.mayReuseExactIdentityCache("collect", online = true, ignoreCache = false))
        assertTrue(LyraFishDispatchPolicy.mayReuseExactIdentityCache("collect", online = false, ignoreCache = false))
        assertTrue(LyraFishDispatchPolicy.mayReuseExactIdentityCache("offline", online = true, ignoreCache = false))
    }

    @Test fun dispatchLedgerTracksExactUtf8BytesLifecycleAndBlocksDuplicateEventGeneration() {
        val ledger = LyraFishDispatchPolicy.DispatchLedger()
        val payload = "[happy] Uy, esta merecía sonar. Canción Ñandú, de Artista."
        val expectedBytes = payload.toByteArray(Charsets.UTF_8).size

        // Cancelled before send => 0 bytes dispatched, event not consumed
        val cancelled = checkNotNull(ledger.reserve("song:e1->m2", "id1"))
        ledger.recordAborted(cancelled)
        assertEquals(0L, ledger.snapshot().dispatchedUtf8Bytes)
        assertEquals(1L, ledger.snapshot().cancelledBeforeSendCount)
        val t1 = checkNotNull(ledger.reserve("song:e1->m2", "id1"))

        // First real send => UTF-8 bytes recorded, duplicate event blocked
        ledger.recordDispatched(t1, payload)
        assertTrue(ledger.reserve("song:e1->m2", "id1") == null)
        assertEquals(1L, ledger.snapshot().duplicateBlockedCount)
        assertEquals(expectedBytes.toLong(), ledger.snapshot().dispatchedUtf8Bytes)
        ledger.recordReady(t1)
        ledger.recordAudible(t1)

        // Second event: ready then discarded (obsolete track skipped before onset)
        val t2 = checkNotNull(ledger.reserve("song:e2->m3", "id2"))
        ledger.recordDispatched(t2, "Son las 4 en punto.")
        ledger.recordReady(t2)
        ledger.recordAborted(t2)

        // Third event: cancelled after send (mid-flight HTTP cancellation)
        val t3 = checkNotNull(ledger.reserve("song:e3->m4", "id3"))
        ledger.recordDispatched(t3, "Buenas noches.")
        ledger.recordAborted(t3)

        val snap = ledger.snapshot()
        assertEquals(3L, snap.dispatchedRequests)
        assertEquals(2L, snap.readyCount)
        assertEquals(1L, snap.audibleCount)
        assertEquals(1L, snap.discardedCount)
        assertEquals(1L, snap.cancelledBeforeSendCount)
        assertEquals(1L, snap.cancelledAfterSendCount)
        assertEquals(1L, snap.duplicateBlockedCount)
    }
}
