package com.mochyy.mochymusic.playback.dj

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.5.10 A1 regression suite: sidecar 1:1 integrity, two-axis mood classification,
 * contextual vetoes (no humor in REFLECTIVE/MIXED/UNKNOWN, no dance outside UPBEAT),
 * min_song_gap cooldowns, and 720-decision simulation with persistence/restart.
 */
class LyraMoodPolicyTest {

    private fun assetFile(rel: String): File =
        listOf(File("src/main/assets", rel), File("app/src/main/assets", rel)).first { it.isFile }

    // Preserve the 3.5.10 regression as an explicit archive-only check. The
    // active 3.5.12 bank uses soft facades/mood preferences instead.
    private val bank by lazy { LyraEditorialBank.parseLegacy(assetFile("fm_personality/lyra_4800.tsv").readText(Charsets.UTF_8)) }
    private val sidecar by lazy { LyraContextPolicySidecar.parseLegacy(assetFile("fm_personality/lyra_context_policy.tsv").readText(Charsets.UTF_8)) }

    @Test fun assetsHaveExactCardinalitiesAndOneToOneSidecarMapping() {
        assertEquals(4800, bank.phrases.size)
        assertEquals(4800, sidecar.entries.size)
        assertEquals(bank.byId.keys, sidecar.entries.keys)
        assertEquals(600, bank.phrases.count { it.category == "greeting" })
        val humorCount = sidecar.entries.values.count { it.intent == "humor" }
        assertTrue("Expected >= 200 humor/observation rows, got $humorCount", humorCount >= 200)

        // Verify 174 interactive rows and 143 command examples exist cleanly
        val interactiveLines = assetFile("fm_personality/lyra_interactive.tsv").readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(175, interactiveLines.size) // 1 header + 174 rows
        val commandLines = assetFile("fm_personality/lyra_commands_v2.tsv").readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(144, commandLines.size) // 1 header + 143 rows
    }

    @Test fun twoAxisMoodClassifierHandlesRequiredTempoModeEnergyCasesConservatively() {
        // 75 BPM minor low energy -> REFLECTIVE
        assertEquals(
            LyraMoodContext.REFLECTIVE,
            LyraMoodPolicy.classify(LyraMoodInput(28_000L, 75f, 0.85f, true, "A minor", 0.78f, 0.25f, 0.30f)),
        )
        // 80 BPM major low energy -> CALM_POSITIVE
        assertEquals(
            LyraMoodContext.CALM_POSITIVE,
            LyraMoodPolicy.classify(LyraMoodInput(28_000L, 80f, 0.82f, true, "C major", 0.75f, 0.28f, 0.35f)),
        )
        // 130 BPM minor high energy -> INTENSE (not party/upbeat)
        assertEquals(
            LyraMoodContext.INTENSE,
            LyraMoodPolicy.classify(LyraMoodInput(30_000L, 130f, 0.90f, true, "F minor", 0.72f, 0.82f, 0.75f)),
        )
        // 128 BPM major active groove -> UPBEAT
        assertEquals(
            LyraMoodContext.UPBEAT,
            LyraMoodPolicy.classify(LyraMoodInput(30_000L, 128f, 0.92f, true, "G major", 0.80f, 0.80f, 0.78f)),
        )
        // 85/170 ambiguous (slow BPM with high energy & strong groove) -> MIXED
        assertEquals(
            LyraMoodContext.MIXED,
            LyraMoodPolicy.classify(LyraMoodInput(25_000L, 85f, 0.80f, true, "D minor", 0.70f, 0.78f, 0.75f)),
        )
        // 128 BPM without reliable mode (key == null) -> never assumes major/UPBEAT, stays INTENSE
        assertEquals(
            LyraMoodContext.INTENSE,
            LyraMoodPolicy.classify(LyraMoodInput(25_000L, 128f, 0.90f, true, null, 0f, 0.80f, 0.78f)),
        )
        // Low energy without reliable mode -> UNKNOWN (never declares REFLECTIVE/sad)
        assertEquals(
            LyraMoodContext.UNKNOWN,
            LyraMoodPolicy.classify(LyraMoodInput(25_000L, 78f, 0.85f, true, null, 0f, 0.25f, 0.30f)),
        )
        // Missing/short reliability (<20s or NaN) -> UNKNOWN
        assertEquals(
            LyraMoodContext.UNKNOWN,
            LyraMoodPolicy.classify(LyraMoodInput(10_000L, 128f, 0.95f, true, "C major", 0.90f, 0.85f, 0.80f)),
        )
        assertEquals(
            LyraMoodContext.UNKNOWN,
            LyraMoodPolicy.classify(LyraMoodInput(25_000L, Float.NaN, 0.95f, true, "C major", 0.90f, Float.NaN, 0.80f)),
        )
        // Explicit melancholic user request restricts to REFLECTIVE
        assertEquals(
            LyraMoodContext.REFLECTIVE,
            LyraMoodPolicy.classify(LyraMoodInput(25_000L, 118f, 0.85f, true, "C major", 0.70f, 0.65f, 0.60f, explicitMoodTag = "música melancólica")),
        )
        // Opening with no confirmed track -> OPENING_NO_TRACK
        assertEquals(
            LyraMoodContext.OPENING_NO_TRACK,
            LyraMoodPolicy.classify(LyraMoodInput(isOpeningNoTrack = true)),
        )
    }

    @Test fun sevenHundredTwentyDecisionsAcrossBandsProfilesMoodsAndRestartRespectAllVetoes() {
        var persisted: String? = null
        var seed = 13
        fun makeRotation() = LyraEditorialRotation(
            bank = bank,
            read = { persisted },
            write = { persisted = it },
            draw = { bound -> seed = (seed * 1103515245 + 12345) and 0x7fffffff; seed % bound },
            sidecar = sidecar,
        )

        var rotation = makeRotation()
        val bands = listOf("dawn", "morning", "afternoon", "night")
        val profiles = listOf("original", "professional", "charismatic", "humor", "energy", "relax")
        val moods = listOf(
            LyraMoodContext.REFLECTIVE,
            LyraMoodContext.CALM_POSITIVE,
            LyraMoodContext.UPBEAT,
            LyraMoodContext.INTENSE,
            LyraMoodContext.MIXED,
            LyraMoodContext.NEUTRAL,
            LyraMoodContext.UNKNOWN,
        )
        var lastId: String? = null
        var lastHumorSong = -100
        var lastPicardiaSong = -100

        for (i in 0 until 720) {
            if (i == 360) {
                // Simulate app restart mid-session: persistence must survive
                rotation = makeRotation()
            }
            val band = bands[i % bands.size]
            val profile = profiles[(i / 4) % profiles.size]
            val mood = moods[i % moods.size]
            val category = if (i % 5 == 0) "temporal" else "song"
            val req = LyraEditorialRequest(
                category = category,
                band = band,
                profile = profile,
                song = "Track $i",
                artist = "Artist ${i % 19}",
                mood = mood,
            )
            val res = rotation.reserve("ev:$i", req, remember = true)
            assertNotNull("Must always find a general fallback for mood=$mood profile=$profile band=$band", res)
            val phrase = res!!.phrase
            val entry = sidecar.get(phrase.id)!!

            // Hard contextual vetoes
            if (mood in setOf(LyraMoodContext.REFLECTIVE, LyraMoodContext.MIXED, LyraMoodContext.UNKNOWN)) {
                assertFalse("No humor/picardia/dance in $mood (${phrase.id})", entry.intent in setOf("humor", "picardia", "dance"))
            }
            if (mood != LyraMoodContext.UPBEAT) {
                assertFalse("No dance outside UPBEAT (${phrase.id})", entry.intent == "dance")
            }
            // Immediate repetition veto
            assertFalse("Immediate duplicate phrase ID at $i", phrase.id == lastId)
            // min_song_gap verification (7 for humor, 5 for picardia)
            if (entry.intent == "humor") {
                assertTrue("Humor gap < 7 at $i (last=$lastHumorSong)", i - lastHumorSong >= 7)
                lastHumorSong = i
            }
            if (entry.intent == "picardia") {
                assertTrue("Picardia gap < 5 at $i (last=$lastPicardiaSong)", i - lastPicardiaSong >= 5)
                lastPicardiaSong = i
            }

            // Revalidation catches mood/track change before playback
            val changedMood = if (mood == LyraMoodContext.UPBEAT) LyraMoodContext.REFLECTIVE else LyraMoodContext.UPBEAT
            assertFalse(rotation.valid(res, req.copy(mood = changedMood), remember = true))
            assertTrue(rotation.valid(res, req, remember = true))
            assertTrue(rotation.markAudible(res))
            lastId = phrase.id
        }
        assertNotNull("Persisted history must be written", persisted)
    }
}

