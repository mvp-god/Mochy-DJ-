package com.mochyy.mochymusic.crossmix

import kotlin.math.abs
import kotlin.math.roundToLong

/** A single bounded candidate from the actual QM complex spectral difference + TempoTrackV2.
 * The Kotlin onset evidence remains the independent local quality check. */
internal object QoreRhythmEngine {
    const val WindowSamples = 30 * 22_050
    private val loaded by lazy { try { System.loadLibrary("qorerhythm"); true } catch (_: LinkageError) { false } catch (_: SecurityException) { false } }
    private external fun nativeTrack(pcm: FloatArray): DoubleArray?
    fun detect(pcm: FloatArray): LongArray? {
        if (pcm.size !in 8 * 22_050..WindowSamples || !loaded) return null
        val result = try { nativeTrack(pcm) } catch (_: LinkageError) { null } ?: return null
        if (result.size !in 8..200 || result.any { !it.isFinite() || it < 0 || it > pcm.size * 1000.0 / 22_050 }) return null
        val beats = LongArray(result.size) { result[it].roundToLong() }
        return beats.takeIf { (1 until it.size).all { i -> it[i] > it[i - 1] } }
    }

    data class Candidate(val beats: LongArray, val bpm: Float, val confidence: Float)
    private data class Quality(val score: Double, val support: Double, val coverage: Double)

    /** Compare common measurement onsets, not incomparable raw engine confidence scores.
     * Only select an empirically better phase-supported grid; preserve tempo changes locally. */
    fun fuse(qm: LongArray, baseline: LongArray, onset: FloatArray, frameTime: (Int) -> Long,
             durationMs: Long, frameLevels: FloatArray? = null): Candidate? {
        if (qm.size < 8 || onset.size < 100 || durationMs < 8_000) return null
        val maximum = onset.maxOrNull() ?: return null
        if (maximum < .05f) return null
        val peaks = ArrayList<Long>()
        val strength = ArrayList<Float>()
        for (i in 1 until onset.lastIndex) {
            if (onset[i] >= .15f * maximum && onset[i] >= onset[i-1] && onset[i] > onset[i+1]) {
                val time = frameTime(i)
                if (time > durationMs) break
                if (peaks.isNotEmpty() && time - peaks.last() < 100) {
                    if (onset[i] > strength.last()) { peaks[peaks.lastIndex] = time; strength[strength.lastIndex] = onset[i] }
                } else { peaks.add(time); strength.add(onset[i]) }
            }
        }
        if (peaks.size < 12) return null
        // When absolute transient levels are available, distinguish prominent pulses
        // from quiet subdivisions (log spectral flux deliberately amplifies hats).
        if (frameLevels != null && frameLevels.size == onset.size) {
            val raw = peaks.map { time ->
                val i = ((time - frameTime(0)) / 11.61).toInt().coerceIn(0, frameLevels.lastIndex)
                var local = 0f
                for (f in (i-2).coerceAtLeast(0)..(i+5).coerceAtMost(frameLevels.lastIndex)) local = maxOf(local, frameLevels[f])
                local
            }
            val sorted = raw.sorted()
            val cutoff = sorted[(sorted.size * .75).toInt().coerceAtMost(sorted.lastIndex)] * .40f
            if (raw.count { it >= cutoff } >= 12) {
                for (i in raw.indices.reversed()) {
                    if (raw[i] < cutoff) { peaks.removeAt(i); strength.removeAt(i) }
                    else strength[i] *= raw[i]
                }
            }
        }
        fun closest(time: Long): Int {
            val index = peaks.binarySearch(time)
            if (index >= 0) return index
            val at = -index - 1
            return when {
                at <= 0 -> 0
                at >= peaks.size -> peaks.lastIndex
                time - peaks[at-1] <= peaks[at] - time -> at-1
                else -> at
            }
        }
        fun quality(beats: LongArray): Quality {
            val usable = beats.filter { it in 0L..durationMs }
            if (usable.size < 12) return Quality(0.0,0.0,0.0)
            val matched = BooleanArray(peaks.size)
            var sum = 0.0
            var hits = 0
            for (beat in usable) {
                val at = closest(beat)
                val error = abs(beat - peaks[at])
                if (error <= 70) {
                    hits++
                    matched[at] = true
                    sum += (1.0 - error / 100.0)
                }
            }
            val precision = sum / usable.size
            val recall = strength.indices.sumOf { if (matched[it]) strength[it].toDouble() else 0.0 } /
                strength.sum().coerceAtLeast(1e-5f)
            val coverage = (usable.last() - usable.first()).toDouble() / durationMs
            val score = if (precision + recall > 0) 2 * precision * recall / (precision + recall) else 0.0
            return Quality(score * coverage.coerceAtMost(1.0), hits.toDouble()/usable.size, coverage)
        }
        val candidates = listOf(qm,
            qm.filterIndexed { i,_ -> i % 2 == 0 }.toLongArray(),
            qm.filterIndexed { i,_ -> i % 2 == 1 }.toLongArray(),
            LongArray(qm.size * 2 - 1) { i -> if (i % 2 == 0) qm[i/2] else (qm[i/2] + qm[i/2+1])/2 })
        val prior = quality(baseline)
        var best: Candidate? = null
        var score = prior.score + .025
        for (option in candidates) {
            if (option.size < 16) continue
            // Shared offset handles window-delay convention; only actual observed onsets can nudge beats.
            for (shift in -100L..100L step 10) {
                val aligned = option.map { time ->
                    val shifted = time + shift
                    val near = peaks[closest(shifted)]
                    if (abs(near - shifted) <= 40) near else shifted
                }.filter { it in 0L..durationMs }.distinct().sorted().toLongArray()
                if (aligned.size < 16) continue
                val gaps = (1 until aligned.size).map { aligned[it] - aligned[it-1] }.sorted()
                val medianGap = gaps[gaps.size/2].toDouble()
                val regular = gaps.count { abs(it - medianGap) <= medianGap * .08 } >= gaps.size * .9
                val period = if (regular) (aligned.last() - aligned.first()).toDouble() / (aligned.size - 1) else medianGap
                val bpm = (60_000.0 / period).toFloat()
                if (bpm !in 55f..205f) continue
                val q = quality(aligned)
                if (q.support < .75 || q.coverage < .65 || q.score < .48 || q.score <= score) continue
                score = q.score
                best = Candidate(aligned, bpm, (q.support * .7 + q.score * .3).toFloat().coerceIn(0f,1f))
            }
        }
        return best
    }
}
