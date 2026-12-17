package com.mochyy.mochymusic.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricsAccuracyPolicyTest {
    @Test fun recognizesLrcRedAliases() {
        assertTrue(LyricsAccuracyPolicy.preferredProvider("lrc.red"))
        assertTrue(LyricsAccuracyPolicy.preferredProvider("LRC_RED"))
        assertFalse(LyricsAccuracyPolicy.preferredProvider("LrcLib"))
    }
    @Test fun wordTimingOutranksLineTiming() {
        assertTrue(LyricsAccuracyPolicy.timingScore(LyricsUtils.SyncKind.WORD) >
            LyricsAccuracyPolicy.timingScore(LyricsUtils.SyncKind.LINE))
    }
    @Test fun acceptsLongIntroAndOutro() {
        assertTrue(LyricsAccuracyPolicy.plausible(listOf(LyricsEntry(25_000L,"Example")),180))
    }
    @Test fun rejectsTimestampBeyondDuration() {
        assertFalse(LyricsAccuracyPolicy.plausible(listOf(LyricsEntry(205_000L,"Example")),180))
    }
    @Test fun rejectsReversedWordTimes() {
        assertFalse(LyricsAccuracyPolicy.plausible(listOf(LyricsEntry(1000L,"Example",listOf(WordTimestamp("Example",2.0,1.0)))),180))
    }
    @Test fun allowsUnknownDurationButRejectsEmpty() {
        assertTrue(LyricsAccuracyPolicy.plausible(listOf(LyricsEntry(1000L,"Example")),0))
        assertFalse(LyricsAccuracyPolicy.plausible(emptyList(),180))
    }
}
