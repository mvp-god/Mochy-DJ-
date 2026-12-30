package com.mochyy.mochymusic.playback.dj

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class LyraEditorialV3RotationTest {
    private fun asset(path: String): String =
        listOf(File("src/main/assets", path), File("app/src/main/assets", path)).first { it.isFile }.readText()
    private val bank by lazy { LyraEditorialBank.parse(asset(LyraEditorialBank.Asset)) }
    private val sidecar by lazy { LyraContextPolicySidecar.parse(asset(LyraContextPolicySidecar.Asset)) }
    private val policy by lazy { LyraEditorialPolicyV3.parse(asset(LyraEditorialPolicyV3.Asset), bank) }
    private val migration by lazy { LyraEditorialPolicyV3.parseMigration(asset(LyraEditorialPolicyV3.MigrationAsset), policy) }

    private fun request(i: Int, mood: LyraMoodContext = LyraMoodContext.UNKNOWN, category: String = "song",
                        genre: String? = null) =
        LyraEditorialRequest(category, "morning", "original", song = "Pista $i", artist = "Artista $i",
            mood = mood, verifiedGenre = genre)

    @Test fun mixedMoodOneHundredSixtyAudiblePresentationsAcrossRestart() {
        var saved: String? = null
        val random = Random(3512)
        fun rotation() = LyraEditorialRotation(bank, { saved }, { saved = it }, { random.nextInt(it) },
            sidecar, policy, clock = { 20_000_000L }, migration = migration)
        var current = rotation()
        val heardIds = mutableSetOf<String>()
        val facades = mutableSetOf<String>()
        var lastOrder = ""
        var streak = 0
        var lastJoke = -100
        for (i in 1..160) {
            if (i == 81) current = rotation()
            val req = request(i, LyraMoodContext.entries[i % LyraMoodContext.entries.size])
            val reservation = requireNotNull(current.reserve("song:$i", req, true))
            val entry = requireNotNull(policy.get(reservation.phrase.id))
            assertTrue(reservation.spokenText.contains("Pista $i"))
            assertTrue(reservation.spokenText.contains("Artista $i"))
            assertEquals("ANY", entry.genreHint)
            assertTrue(heardIds.add(entry.id))
            facades += entry.facade
            streak = if (entry.order == lastOrder) streak + 1 else 1
            assertTrue("order streak $streak", streak <= 2)
            lastOrder = entry.order
            if (entry.facade == "humor") {
                assertTrue("joke gap", i - lastJoke >= 7)
                assertTrue(i >= 7)
                lastJoke = i
            }
            assertTrue(current.valid(reservation, req, true))
            assertTrue(current.markAudible(reservation))
        }
        assertTrue(facades.size >= 4)
        assertTrue(saved!!.startsWith("v2;"))
    }

    @Test fun neutralContextCanUseHumorButOnlyAfterSongGap() {
        val random = Random(24)
        val rotation = LyraEditorialRotation(bank, draw = { random.nextInt(it) }, sidecar = sidecar,
            editorialPolicy = policy)
        var count = 0
        var last = -100
        for (i in 1..180) {
            val req = request(i, LyraMoodContext.NEUTRAL).copy(profile = "humor")
            val r = requireNotNull(rotation.reserve("n:$i", req, true))
            if (policy.get(r.phrase.id)?.facade == "humor") {
                assertTrue(i >= 7 && i - last >= 7)
                last = i
                count++
            }
            assertTrue(rotation.markAudible(r))
        }
        assertTrue("Humor is occasional, not prohibited", count in 1..26)
    }

    @Test fun genreHintRequiresVerifiedExactTagAndCadence() {
        val specific = policy.entries.values.first { it.genreHint != "ANY" }
        assertFalse(policy.genreAllowed(specific, null))
        assertFalse(policy.genreAllowed(specific, "unrelated"))
        assertTrue(policy.genreAllowed(specific, "other, " + specific.genreHint))
        val random = Random(88)
        val rotation = LyraEditorialRotation(bank, draw = { random.nextInt(it) }, sidecar = sidecar,
            editorialPolicy = policy)
        var last = -100
        for (i in 1..100) {
            val req = request(i, genre = specific.genreHint)
            val r = requireNotNull(rotation.reserve("g:$i", req, true))
            val selected = requireNotNull(policy.get(r.phrase.id))
            if (selected.genreHint != "ANY") {
                assertEquals(specific.genreHint, selected.genreHint)
                assertTrue(i >= 15 && i - last >= 15)
                last = i
            }
            assertTrue(rotation.markAudible(r))
        }
    }

    private fun reservePresentation(rotation: LyraEditorialRotation, i: Int, band: String = "morning",
                                    remember: Boolean = true): LyraEditorialReservation {
        val req = request(i, category = "temporal").copy(band = band)
        return rotation.reserve("p:$i", req, remember)
            ?: requireNotNull(rotation.reserve("p:$i", req.copy(category = "song"), remember))
    }

    @Test fun temporalEveryFourthAudiblePresentationAcrossRestartWithoutClockDelay() {
        var saved: String? = null
        fun rotation() = LyraEditorialRotation(bank, { saved }, { saved = it }, { 0 },
            sidecar, policy, clock = { 20_000_000L }, migration = migration)
        var current = rotation()
        val heard = mutableSetOf<String>()
        for (i in 1..16) {
            if (i == 4 || i == 9) current = rotation()
            val band = if (i < 9) "morning" else "afternoon"
            val selected = reservePresentation(current, i, band)
            assertEquals(if (i % 4 == 0) "temporal" else "song", selected.phrase.category)
            if (selected.phrase.category == "temporal") assertEquals(band, selected.phrase.band)
            assertTrue(heard.add(selected.phrase.id))
            assertTrue(current.markAudible(selected))
        }
    }

    @Test fun cancelledTemporalDoesNotConsumeFourthSongSlotOrAllowSecondPendingTemporal() {
        val rotation = LyraEditorialRotation(bank, draw = { 0 }, sidecar = sidecar, editorialPolicy = policy)
        for (i in 1..3) assertTrue(rotation.markAudible(reservePresentation(rotation, i)))
        val pending = reservePresentation(rotation, 4)
        assertEquals("temporal", pending.phrase.category)
        assertNull(rotation.reserve("separate-temporal", request(5, category = "temporal"), true))
        rotation.cancel(pending)
        assertFalse(rotation.markAudible(pending))
        val replacement = reservePresentation(rotation, 5, "night")
        assertEquals("temporal", replacement.phrase.category)
        assertEquals("night", replacement.phrase.band)
        assertTrue(rotation.markAudible(replacement))
        assertNull(rotation.reserve("too-soon", request(6, category = "temporal"), true))
    }

    @Test fun legacySevenFieldV2HistoryMigratesWithoutResettingHeardIds() {
        val oldSongIds = bank.phrases.filter { it.category == "song" }.take(3).map { it.id }
        val historical = oldSongIds.mapIndexed { idx, id -> "$id:${idx+1}" }.joinToString(",")
        var saved: String? = "v2;3:0:0:20000000:none:0:none;$historical"
        val rotation = LyraEditorialRotation(bank, { saved }, { saved = it }, { 0 },
            sidecar, policy, clock = { 20_000_000L }, migration = migration)
        val fourth = reservePresentation(rotation, 4)
        assertEquals("temporal", fourth.phrase.category)
        assertTrue(rotation.markAudible(fourth))
        val restored = saved!!.split(';', limit = 3)
        assertEquals(8, restored[1].split(':').size)
        assertTrue(oldSongIds.all { restored[2].contains(it + ":") })
    }

    @Test fun onlyActuallyHeardMigrationAndInformativeIdsSurviveVersionChange() {
        val mapping = migration.entries.first()
        var saved: String? = "v1;${mapping.value}:1,LY-CON-0001:2"
        val rotation = LyraEditorialRotation(bank, { saved }, { saved = it }, { 0 },
            sidecar, policy, clock = { 50_000_000L }, migration = migration)
        val r = requireNotNull(rotation.reserve("new", request(1), true))
        assertTrue(rotation.markAudible(r))
        val encoded = saved!!.split(';', limit = 3)[2].split(',').associate {
            it.substringBefore(':') to it.substringAfter(':').toLong()
        }
        migration.filterValues { it == mapping.value }.keys.forEach { assertTrue(it in encoded) }
        assertEquals(2L, encoded["LY-CON-0001"])
        if (mapping.value !in migration.filterValues { it == mapping.value }.keys && r.phrase.id != mapping.value)
            assertFalse(mapping.value in encoded)
    }

    @Test fun cancelledAndPrivateReservationsDoNotPersistOrConsumePublicMemory() {
        var saved: String? = null
        val rotation = LyraEditorialRotation(bank, { saved }, { saved = it }, { 0 }, sidecar, policy)
        val req = request(1)
        val pending = requireNotNull(rotation.reserve("pending", req, true))
        rotation.cancel(pending)
        assertFalse(rotation.markAudible(pending))
        val priv = requireNotNull(rotation.reserve("private", req, false))
        assertTrue(rotation.markAudible(priv))
        assertNull(saved)
        rotation.clearPrivate()
        val pub = requireNotNull(rotation.reserve("public", req, true))
        assertEquals(pending.phrase.id, pub.phrase.id)
        assertTrue(rotation.markAudible(pub))
        assertNotNull(saved)
    }
}
