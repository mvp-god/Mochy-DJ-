package com.mochyy.mochymusic.playback.dj

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class FmTemporalAnnouncementsTest {
    @Test fun localHourBoundaries() {
        val bands = listOf(FmTimeBand.DAWN, FmTimeBand.MORNING, FmTimeBand.AFTERNOON, FmTimeBand.NIGHT)
        for ((index, range) in listOf(0..5, 6..11, 12..18, 19..23).withIndex()) {
            range.forEach { assertEquals(bands[index], FmTimeBand.fromHour(it)) }
        }
    }

    @Test fun actualAssetsRetainThreeThousandExpressionsAndFiftyPerBand() {
        val assets = File("src/main/assets").takeIf { it.isDirectory } ?: File("app/src/main/assets")
        val engine = FmPersonalityEngine { File(assets, it).readText() }
        val profiles = FmPersonality.values()
        val bands = FmTimeBand.values()
        val ordinary = profiles.sumOf { profile ->
            val bank = engine.bank(profile)
            FmIntervention.values().sumOf { kind -> bank.entries(kind).size }
        }
        val phrases = mutableListOf<String>()
        bands.forEach { band ->
            val perBand = profiles.flatMap { profile -> engine.temporal.entries(band,profile) }
            assertEquals(FmTemporalBank.PER_BAND, perBand.size)
            phrases += perBand
        }
        assertEquals(200, phrases.size)
        assertEquals(200, phrases.distinct().size)
        assertEquals(3000, ordinary + phrases.size)
        assertEquals(200, engine.bank(FmPersonality.ORIGINAL).entries(FmIntervention.SONG).size)
    }

    @Test fun rotationIsSeparateByBandAndProfile() {
        val assets = File("src/main/assets").takeIf { it.isDirectory } ?: File("app/src/main/assets")
        val engine = FmPersonalityEngine { File(assets, it).readText() }
        val bank = engine.temporal
        val keys = FmTimeBand.values().flatMap { band -> FmPersonality.values().map { bank.rotationKey(band,it) } }
        assertEquals(24, keys.distinct().size)
        assertFalse(keys.contains(engine.rotationKey(FmPersonality.ORIGINAL,FmIntervention.SONG)))
        val bag = FmPhraseRotation(draw = { 0 })
        val style = FmPersonality.PROFESSIONAL
        val dawn = bank.entries(FmTimeBand.DAWN,style)
        val key = bank.rotationKey(FmTimeBand.DAWN,style)
        val first = bag.peek(key,dawn.size)
        assertEquals(first,bag.peek(key,dawn.size))
        bag.consume(key,dawn.size)
        assertNotEquals(first,bag.peek(key,dawn.size))
    }

    @Test fun rejectedPreparationDoesNotConsumeTemporalDecision() {
        var calls = 0
        val cadence = FmTemporalCadence { calls++; 0 }
        assertTrue(cadence.prefersTemporal("a"))
        assertTrue(cadence.prefersTemporal("a"))
        assertEquals(1,calls)
        cadence.consumed(true)
        assertFalse(cadence.prefersTemporal("b"))
        cadence.consumed(false)
        assertTrue(cadence.prefersTemporal("c"))
        assertEquals(2,calls)
    }

    @Test fun randomCadenceAveragesThirtyPercentWithoutAdjacentTemporalSpeech() {
        val random = Random(294)
        val cadence = FmTemporalCadence { random.nextInt(it) }
        var temporal = 0
        var last = false
        repeat(10_000) {
            val choice = cadence.prefersTemporal(it.toString())
            assertFalse(last && choice)
            if (choice) temporal++
            cadence.consumed(choice)
            last = choice
        }
        assertTrue("temporal=$temporal",temporal in 2800..3200)
    }

    @Test fun shortPauseOrLocutorToggleRetainsGreetingAndLongIdleCanWelcomeAgain() {
        val scheduler = FmSmartScheduler()
        val intelligence = FmIntelligence()
        assertTrue(intelligence.greetingDue(true,0))
        intelligence.consumeGreeting()
        assertFalse(scheduler.newSession(1000,true))
        scheduler.reset(preserveIdle = true)
        assertFalse(scheduler.newSession(2000,false))
        assertFalse(scheduler.newSession(5000,true))
        assertFalse(intelligence.greetingDue(true,5000))
        assertFalse(scheduler.newSession(6000,false))
        scheduler.reset(preserveIdle = true)
        assertTrue(scheduler.newSession(906000,true))
        intelligence.resetGreeting()
        assertTrue(intelligence.greetingDue(true,906000))
        assertFalse(intelligence.greetingDue(false,906000))
    }
}
