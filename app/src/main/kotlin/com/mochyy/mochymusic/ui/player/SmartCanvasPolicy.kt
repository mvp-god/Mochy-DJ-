package com.mochyy.mochymusic.ui.player

import kotlin.math.abs
import kotlin.math.sqrt

/** Only actual decoded pixels count as evidence. No OCR or title/credit detector is implied. */
internal object SmartCanvasPolicy {
    const val DurationMs = 8_000L
    const val MaxSourceBytes = 64L * 1024 * 1024

    data class Clip(val startMs: Long, val endMs: Long)
    data class Frame(val positionMs: Long, val light: Double, val contrast: Double, val movement: Double?)
    data class Choice(val sourceIdentity: String, val durationMs: Long, val startMs: Long)

    fun clip(durationMs: Long, startMs: Long): Clip? {
        if (durationMs <= 0) return null
        val length = minOf(DurationMs, durationMs)
        val start = startMs.coerceIn(0, durationMs - length)
        return Clip(start, start + length)
    }

    fun restore(choice: Choice?, sourceIdentity: String, durationMs: Long): Clip? =
        choice?.takeIf { it.sourceIdentity == sourceIdentity && it.durationMs == durationMs }
            ?.let { clip(durationMs, it.startMs) }

    fun completeCache(length: Long, contiguous: Boolean): Boolean =
        length in 1..MaxSourceBytes && contiguous

    fun qualityAllowed(width: Int, height: Int, highQuality: Boolean): Boolean =
        width > 0 && height > 0 &&
            minOf(width, height) <= (if (highQuality) 1080 else 720) &&
            maxOf(width, height) <= (if (highQuality) 1920 else 1280)

    fun luminance(pixels: IntArray): DoubleArray = DoubleArray(pixels.size) { i ->
        val pixel = pixels[i]
        (.2126 * (pixel ushr 16 and 255) + .7152 * (pixel ushr 8 and 255) + .0722 * (pixel and 255)) / 255.0
    }

    fun frame(positionMs: Long, pixels: DoubleArray, previous: DoubleArray?): Frame {
        require(pixels.isNotEmpty())
        val light = pixels.average()
        val contrast = sqrt(pixels.sumOf { (it - light) * (it - light) } / pixels.size)
        val movement = previous?.takeIf { it.size == pixels.size }?.let { prev ->
            pixels.indices.sumOf { abs(pixels[it] - prev[it]) } / pixels.size
        }
        return Frame(positionMs, light, contrast, movement)
    }

    /** Candidate starts are measured within the middle 30–70%; no inferred scene with missing samples. */
    fun automatic(durationMs: Long, frames: Collection<Frame>): Clip? {
        if (durationMs <= 0) return null
        if (durationMs <= DurationMs) return clip(durationMs, 0)
        val first = (durationMs * .30).toLong()
        val last = (durationMs * .70).toLong().coerceAtMost(durationMs - DurationMs)
        if (first > last) return null
        val sorted = frames.filter { it.positionMs in 0..durationMs }.distinctBy { it.positionMs }.sortedBy { it.positionMs }
        val starts = (listOf(first, last) + sorted.map { it.positionMs }).distinct().filter { it in first..last }
        return starts.mapNotNull { start ->
            val clip = clip(durationMs, start) ?: return@mapNotNull null
            val seen = sorted.filter { it.positionMs in clip.startMs..clip.endMs }
            if (seen.size < 4 || seen.first().positionMs - start > 1_650 ||
                clip.endMs - seen.last().positionMs > 1_650 ||
                seen.zipWithNext().any { (a,b) -> b.positionMs - a.positionMs > 2_000 }) return@mapNotNull null
            if (seen.any { it.light !in 0.12..0.88 || it.contrast < .035 }) return@mapNotNull null
            val movement = seen.drop(1).mapNotNull { it.movement }
            if (movement.size < 3 || movement.any { it > .42 } || movement.average() < .025) return@mapNotNull null
            clip to (movement.average() - abs(seen.map { it.light }.average() - .52) * .15)
        }.maxByOrNull { it.second }?.first
    }
}
