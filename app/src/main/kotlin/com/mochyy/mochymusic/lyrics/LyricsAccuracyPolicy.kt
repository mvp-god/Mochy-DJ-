package com.mochyy.mochymusic.lyrics

internal object LyricsAccuracyPolicy {
    fun preferredProvider(name: String): Boolean =
        name.lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit) == "lrcred"

    fun timingScore(sync: LyricsUtils.SyncKind): Int = when (sync) {
        LyricsUtils.SyncKind.WORD -> 50_000
        else -> 0
    }

    // Conservative structural validation, not acoustic alignment. Long instrumental
    // introductions and outros, simultaneous voices and line overlaps remain valid.
    fun plausible(lines: List<LyricsEntry>, durationSec: Int): Boolean {
        if (lines.isEmpty()) return false
        val limit = if (durationSec > 0) durationSec.toLong()*1000 + 3000L else Long.MAX_VALUE
        return lines.all { line ->
            line.time in 0..limit &&
                (line.syllables ?: line.words).orEmpty().all { word ->
                    word.startTime.isFinite() && word.endTime.isFinite() &&
                        word.startTime >= 0.0 && word.endTime >= word.startTime &&
                        word.endTime * 1000 <= limit.toDouble()
                }
        }
    }
}
