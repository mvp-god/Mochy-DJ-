package com.mochyy.mochymusic.playback.dj

import org.junit.Assert.*
import org.junit.Test

class FmSmartSchedulerTest {
    private val song = FmIntervention.SONG
    private val greet = FmIntervention.GREETING
    private val hour = FmIntervention.HOUR
    private val facts = FmIntervention.FACT
    private val weather = FmIntervention.WEATHER
    private val news = FmIntervention.NEWS
    private val context = FmIntervention.CONTEXT

    @Test fun greetingAndFirstSongShareOnePlan() {
        val s = FmSmartScheduler()
        assertEquals(listOf(greet,song), s.select(0,setOf(song,greet,hour),false))
        s.finished(listOf(greet,song),1000)
        assertTrue(s.select(2000,setOf(hour),false).isEmpty())
        assertEquals(listOf(hour),s.select(9000,setOf(hour),false))
    }
    @Test fun greetingWithoutSongAnnouncements() {
        assertEquals(listOf(greet),FmSmartScheduler().select(0,setOf(greet),false))
    }
    @Test fun overdueServicesWinAgainstContinuousSongs() {
        val s = FmSmartScheduler()
        assertEquals(listOf(song),s.select(0,setOf(song,hour),false))
        s.finished(listOf(song),1000)
        s.select(10000,setOf(song,hour),false)
        assertEquals(listOf(hour),s.select(21000,setOf(song,hour),false))
    }
    @Test fun simultaneousPeriodicServicesAreAllServed() {
        val s = FmSmartScheduler()
        val pending = mutableSetOf(hour,weather,news,facts,context)
        val heard = mutableListOf<FmIntervention>()
        for (i in 0..4) {
            val now = i*10000L
            val chosen = s.select(now,pending,false).single()
            pending.remove(chosen); heard += chosen
            s.finished(listOf(chosen),now)
        }
        assertEquals(hour,heard.first())
        assertEquals(5,heard.distinct().size)
        assertTrue(pending.isEmpty())
    }
    @Test fun transitionDoesNotConsumePeriodicEvent() {
        val s = FmSmartScheduler()
        assertTrue(s.select(0,setOf(news),true).isEmpty())
        assertEquals(listOf(song),s.select(1000,setOf(song,news),true))
        s.finished(listOf(song),2000)
        assertEquals(listOf(news),s.select(21000,setOf(song,news),false))
    }
    @Test fun canceledPreparationDoesNotLoseEventAndIsThrottled() {
        val s = FmSmartScheduler()
        assertEquals(listOf(hour),s.select(0,setOf(hour),false))
        s.attempted(listOf(hour),1000)
        assertTrue(s.select(2000,setOf(hour),false).isEmpty())
        assertEquals(listOf(hour),s.select(5000,setOf(hour),false))
    }
    @Test fun longIdleResetsSessionButBriefPauseDoesNot() {
        val s = FmSmartScheduler()
        assertFalse(s.newSession(0,true))
        assertFalse(s.newSession(1000,false))
        assertFalse(s.newSession(4000,true))
        assertFalse(s.newSession(5000,false))
        assertTrue(s.newSession(905000,true))
        assertFalse(s.newSession(905001,true))
    }
    @Test fun longerPendingWindowDoesNotReplayOldSlots() {
        val h = HourSchedule(240000L)
        val wall = HourSchedule.clockSlot(1_800_000_000_000L,5)
        h.tick(0,wall,true,true,5,true)
        assertTrue(h.tick(300000,wall+300000,true,true,5,true))
        assertTrue(h.pending(420000))
        h.consumed()
        assertFalse(h.pending(420001))
        assertTrue(h.tick(600000,wall+600000,true,true,5,true))
        assertFalse(h.pending(840000))
    }
    @Test fun canceledAndFailedFetchRetryAfterOneMinute() {
        val r = FmRefreshSchedule()
        assertTrue(r.due(0))
        r.started(0)
        assertFalse(r.due(59999))
        assertTrue(r.due(60000))
        r.completed(70000,false)
        assertFalse(r.due(129999))
        assertTrue(r.due(130000))
    }
    @Test fun successfulFetchRefreshesAfterThirtyMinutes() {
        val r=FmRefreshSchedule()
        r.started(0); r.completed(1000,true)
        assertFalse(r.due(1800999))
        assertTrue(r.due(1801000))
        r.reset(); assertTrue(r.due(1801001))
    }
    @Test fun repeatedPlaybackSimulations() {
        for (minutes in listOf(30,60,120)) {
            val scheduler = FmSmartScheduler()
            val timers = mapOf(hour to HourSchedule(240000L),facts to HourSchedule(600000L),
                weather to HourSchedule(600000L),news to HourSchedule(600000L),context to HourSchedule(600000L))
            val intervals = mapOf(hour to 5,facts to 10,weather to 15,news to 10,context to 5)
            val counts = mutableMapOf<FmIntervention,Int>()
            var songPending=true
            var greeted=false
            val base=HourSchedule.clockSlot(1_800_000_000_000L,5)
            for (sec in 0..minutes*60) {
                val now=sec*1000L
                if (sec%180==0) songPending=true
                val ready=mutableSetOf<FmIntervention>()
                if (songPending) ready+=song
                if (!greeted) ready+=greet
                for ((kind,timer) in timers) if (timer.tick(now,base+now,true,true,intervals.getValue(kind),kind==hour)) ready+=kind
                val plan=scheduler.select(now,ready,sec%180 in 0..12 && sec>0)
                if (plan.isNotEmpty()) {
                    for (kind in plan) {
                        counts[kind]=(counts[kind]?:0)+1
                        timers[kind]?.consumed()
                        if (kind==song) songPending=false
                        if (kind==greet) greeted=true
                    }
                    scheduler.finished(plan,now+3000L)
                }
            }
            assertEquals(1,counts[greet])
            assertTrue((counts[song]?:0)>=minutes/3)
            assertTrue((counts[hour]?:0)>=minutes/5-1)
            for (kind in listOf(facts,weather,news,context)) assertTrue("missing $kind in $minutes", (counts[kind]?:0)>=minutes/intervals.getValue(kind)-1)
        }
    }
    @Test fun disablingFeatureRemovesPendingCandidate() {
        val s=FmSmartScheduler()
        assertEquals(listOf(news),s.select(0,setOf(news),false))
        assertTrue(s.select(1000,emptySet(),false).isEmpty())
        assertEquals(listOf(song),s.select(30000,setOf(song),false))
    }
    @Test fun freshOpeningWinsWithoutLosingPeriodicEvent() {
        val s = FmSmartScheduler()
        assertEquals(listOf(hour), s.select(0, setOf(hour), false))
        s.finished(listOf(hour), 1_000)
        assertEquals(listOf(song), s.select(1_500, setOf(song, news), false, preferOpening = true))
        s.finished(listOf(song), 6_000)
        assertTrue(s.select(7_000, setOf(news), false).isEmpty())
        assertEquals(listOf(news), s.select(14_000, setOf(news), false))
    }
    @Test fun freshSongWinsOverOverdueEventButAfterSongPeriodicRemains() {
        val s = FmSmartScheduler()
        s.select(0, setOf(news), true)
        assertEquals(listOf(song), s.select(25_000, setOf(song, news), false, preferOpening = true))
        s.finished(listOf(song), 27_000)
        assertEquals(listOf(news), s.select(35_000, setOf(news), false))
    }
    @Test fun changingTracksClearsOnlyOutgoingSongRetry() {
        val s = FmSmartScheduler()
        s.attempted(listOf(song, hour), 1_000)
        assertTrue(s.select(2_000, setOf(song, hour), false, preferOpening = true).isEmpty())
        s.trackChanged()
        assertEquals(listOf(song), s.select(2_001, setOf(song, hour), false, preferOpening = true))
        assertTrue(s.select(2_002, setOf(hour), false).isEmpty())
    }
    @Test fun overdueClockBypassesCooldownOnlyOutsideGreetingAndTransition() {
        val s = FmSmartScheduler()
        s.finished(listOf(facts), 1000)
        assertEquals(listOf(hour), s.select(2000, setOf(song,hour), false, preferOpening=true, urgentClock=true))
        assertEquals(listOf(greet,song), s.select(2001,setOf(song,greet,hour),false,preferOpening=true,urgentClock=true))
        assertEquals(listOf(song), s.select(2002,setOf(song,hour),true,preferOpening=true,urgentClock=true))
    }
}
