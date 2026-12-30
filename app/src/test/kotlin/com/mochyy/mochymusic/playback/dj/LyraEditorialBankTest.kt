package com.mochyy.mochymusic.playback.dj

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LyraEditorialBankTest {
    companion object {
        private val raw by lazy {
            val suffix = LyraEditorialBank.Asset
            listOf(File("src/main/assets", suffix), File("app/src/main/assets", suffix))
                .first { it.isFile }.readText(Charsets.UTF_8)
        }
        private val bank by lazy { LyraEditorialBank.parse(raw) }
    }

    private fun song(
        title: String = "Track One",
        artist: String = "Artist One",
        band: String = "afternoon",
        profile: String = "charismatic",
        evidence: Set<String> = emptySet()
    ) = LyraEditorialRequest("song", band, profile, evidence, title, artist)

    private fun fails(block: () -> Unit) {
        try {
            block()
            fail("Malformed bank accepted")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun fullAssetContractAndLocalTimeBands() {
        assertEquals(3397, bank.phrases.size)
        assertEquals(3397, bank.byId.size)
        assertEquals(LyraEditorialBank.Counts, bank.phrases.groupingBy { it.category }.eachCount())
        val temporalBands = mapOf("dawn" to 95, "morning" to 91, "afternoon" to 85, "night" to 74)
        val greetingBands = mapOf("dawn" to 113, "morning" to 104, "afternoon" to 121, "night" to 95)
        for (band in LyraEditorialBank.Bands) {
            assertEquals(temporalBands.getValue(band), bank.phrases.count { it.category == "temporal" && it.band == band })
            assertEquals(greetingBands.getValue(band), bank.phrases.count { it.category == "greeting" && it.band == band })
        }
        assertFalse(bank.phrases.any { it.category == "hour" || it.category == "news" })
        assertEquals("dawn", LyraEditorialBank.band(5))
        assertEquals("morning", LyraEditorialBank.band(6))
        assertEquals("afternoon", LyraEditorialBank.band(12))
        assertEquals("night", LyraEditorialBank.band(19))
        assertEquals("", LyraEditorialBank.band(24))
    }

    @Test fun rejectsDamagedRowsAndMissingSlots() {
        fails { LyraEditorialBank.parse(raw.replaceFirst("semantic_family", "bad_header")) }
        fails { LyraEditorialBank.parse(raw.replaceFirst("LY-SON-0002", "LY-SON-0001")) }
        fails { LyraEditorialBank.parse(raw.replaceFirst("{canción}", "{unsupported}")) }
        fails { LyraEditorialBank.parse(raw.lineSequence().dropLastSafe().joinToString("\n")) }
    }

    @Test fun genericSongIdentityDoesNotClaimUnconfirmedContext() {
        val ordinary = bank.candidates(song())
        assertTrue(ordinary.isNotEmpty())
        assertTrue(ordinary.all { it.requiredEvidence == "cancion_confirmada" })
        val richer = bank.candidates(song(evidence = setOf("energia_alta", "dato_musical_verificado")))
        assertTrue(richer.size > ordinary.size)
        assertTrue(richer.any { it.requiredEvidence == "energia_alta" })
        assertTrue(richer.none { it.requiredEvidence == "favorita_confirmada" })
        assertTrue(bank.candidates(song(title = "")).isEmpty())
        assertTrue(bank.candidates(song(artist = "[]")).isEmpty())
    }

    @Test fun factAndWeatherNeedBothEvidenceAndValue() {
        val fact = LyraEditorialRequest("fact", "night", "relax", fact = "Un dato confirmado.")
        assertTrue(bank.candidates(fact).isEmpty())
        assertTrue(bank.candidates(fact.copy(evidence = setOf("dato_verificado"))).isNotEmpty())
        assertTrue(bank.candidates(fact.copy(evidence = setOf("dato_verificado"), fact = null)).isEmpty())
        val weather = LyraEditorialRequest("weather", "night", "relax", weather = "El reporte actual.")
        assertTrue(bank.candidates(weather).isEmpty())
        val actual = bank.candidates(weather.copy(evidence = setOf("clima_verificado")))
        assertTrue(actual.isNotEmpty())
        assertTrue(actual.all { it.requiredEvidence == "clima_verificado" })
    }

    @Test fun metadataCannotInsertFishCueOrRecursiveSlot() {
        val request = song(title = "[excited] {artista}", artist = "<break> artista")
        val phrase = bank.candidates(request).first()
        val rendered = phrase.render(request)!!
        assertEquals(false, rendered.any { it in "[]{}<>" })
        assertTrue(rendered.contains("excited"))
        assertTrue(rendered.contains("break artista"))
        assertFalse(rendered.contains("{canción}"))
    }

    @Test fun temporalSelectionNeverCrossesBandAndRevalidatesStagedText() {
        val r = LyraEditorialRotation(bank, draw = { 0 })
        val request = song(band = "morning").copy(category = "temporal")
        val a = r.reserve("prepared", request, true)!!
        assertEquals("morning", a.phrase.band)
        assertTrue(r.valid(a, request, true))
        assertFalse(r.valid(a, request.copy(band = "afternoon"), true))
        assertFalse(r.valid(a, request.copy(song = "another track"), true))
        assertFalse(r.valid(a, request.copy(profile = "relax"), true))
        assertFalse(r.valid(a, request, false))
    }

    @Test fun reserveAvoidsActiveAnchorCollisionAndDoesNotConsumeUnheardWork() {
        val r = LyraEditorialRotation(bank, draw = { 0 })
        val req = song()
        val a = r.reserve("A", req, true)!!
        assertSame(a, r.reserve("A", req, true))
        val b = r.reserve("B", req.copy(song = "Track Two"), true)!!
        assertNotEquals(a.phrase.id, b.phrase.id)
        assertTrue(a.phrase.anchors.intersect(b.phrase.anchors).isEmpty())
        assertEquals(2, r.progress(req, true).pending)
        assertEquals(0, r.progress(req, true).heard)
        r.cancel(b)
        assertFalse(r.markAudible(b))
        assertEquals(1, r.progress(req, true).pending)
        assertTrue(r.markAudible(a))
        assertFalse(r.markAudible(a))
        assertEquals(1, r.progress(req, true).heard)
    }

    @Test fun audibleHistorySurvivesRestartAndPersonalityOrDayChangeWithoutMetadata() {
        var saved: String? = null
        fun rotation() = LyraEditorialRotation(bank, read = { saved }, write = { saved = it }, draw = { 0 })
        val first = rotation()
        val a = first.reserve("secret event key", song(), true)!!
        assertTrue(first.markAudible(a))
        assertTrue(saved!!.contains(a.phrase.id))
        assertFalse(saved!!.contains("secret event"))
        assertFalse(saved!!.contains("Track One"))
        assertFalse(saved!!.contains("Artist One"))
        val next = rotation()
        assertEquals(1, next.progress(song(band = "morning", profile = "relax"), true).heard)
        val b = next.reserve("next", song(band = "morning", profile = "relax"), true)!!
        assertNotEquals(a.phrase.id, b.phrase.id)
        assertTrue(a.phrase.anchors.intersect(b.phrase.anchors).isEmpty())
    }

    @Test fun privateRotationDoesNotLoadOrWritePublicHistory() {
        var readCount = 0
        var writes = 0
        val r = LyraEditorialRotation(bank, read = { readCount++; null }, write = { writes++ }, draw = { 0 })
        val req = song()
        val a = r.reserve("private", req, false)!!
        assertTrue(r.markAudible(a))
        assertEquals(0, readCount)
        assertEquals(0, writes)
        assertEquals(1, r.progress(req, false).heard)
        r.clearPrivate()
        assertEquals(0, r.progress(req, false).heard)
        assertEquals(0, r.progress(req, true).heard)
        assertEquals(1, readCount)
        assertEquals(0, writes)
    }

    @Test fun sixtyAudibleTracksNeverRepeatIdentityAndUseRecentAnchorsWhenAlternativesExist() {
        val r = LyraEditorialRotation(bank, draw = { 0 })
        val heard = linkedSetOf<String>()
        val previous = ArrayDeque<Set<String>>()
        repeat(60) { index ->
            val req = song(title = "Track " + index)
            val a = r.reserve("event" + index, req, true)!!
            assertTrue(heard.add(a.phrase.id))
            assertTrue(previous.flatten().toSet().intersect(a.phrase.anchors).isEmpty())
            assertTrue(r.markAudible(a))
            previous.addLast(a.phrase.anchors)
            if (previous.size > 20) previous.removeFirst()
        }
        assertEquals(60, r.progress(song(), true).heard)
    }

    @Test fun lastUnheardRecordRemainsReachableWhenItsAnchorIsRecent() {
        // The approved editorial rows have distinct idea anchors. The unmodified
        // informational records retain shared anchors; exercise exhaustion there.
        val req = LyraEditorialRequest("fact", "night", "relax", evidence = setOf("dato_verificado"),
            fact = "Un dato confirmado.")
        val candidates = bank.candidates(req)
        val pair = candidates.asSequence().mapNotNull { a ->
            candidates.firstOrNull { b -> b.id != a.id && a.anchors.any { it in b.anchors } }?.let { a to it }
        }.first()
        val last = pair.first
        val recent = pair.second
        val ids = candidates.filter { it.id != last.id && it.id != recent.id }.map { it.id } + recent.id
        // Use a real persisted-state envelope from the current rotation, rather
        // than assuming an older editorial history version is still active.
        var state: String? = null
        val seed = LyraEditorialRotation(bank, write = { state = it }, draw = { 0 })
        assertTrue(seed.markAudible(seed.reserve("seed", req, true)!!))
        val prefix = state!!.substringBefore(';')
        val saved = prefix + ";" + ids.mapIndexed { i, id -> id + ":" + (i + 1) }.joinToString(",")
        val r = LyraEditorialRotation(bank, read = { saved }, draw = { 0 })
        assertEquals(1, r.progress(req, true).remaining)
        assertEquals(last.id, r.reserve("finish compatible cycle", req, true)!!.phrase.id)
    }

    private fun Sequence<String>.dropLastSafe(): List<String> =
        toList().filter { it.isNotBlank() }.dropLast(1)
}


