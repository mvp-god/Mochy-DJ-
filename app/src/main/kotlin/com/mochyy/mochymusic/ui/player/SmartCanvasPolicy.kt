package com.mochyy.mochymusic.ui.player

import kotlin.math.abs
import kotlin.math.sqrt

/** Only actual decoded pixels count as evidence. No OCR or title/credit detector is implied. */
internal object SmartCanvasPolicy {
    const val DurationMs = 8_000L
    const val MaxSourceBytes = 64L * 1024 * 1024

    enum class DurationOption(val seconds: Int, val ms: Long) {
        S8(8, 8_000L),
        S15(15, 15_000L),
        S30(30, 30_000L);

        companion object {
            fun fromSeconds(seconds: Int?): DurationOption = entries.firstOrNull { it.seconds == seconds } ?: S8
            fun fromMs(ms: Long?): DurationOption = entries.firstOrNull { it.ms == ms } ?: S8
        }
    }

    data class Clip(val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }
    data class Frame(val positionMs: Long, val light: Double, val contrast: Double, val movement: Double?)
    data class Choice(
        val sourceIdentity: String,
        val durationMs: Long,
        val startMs: Long,
        val requestedMs: Long = DurationMs,
    )

    /** Privacy-safe visual diagnostic summary (no URLs or titles). */
    data class VisualDiagnostic(
        val mode: String,
        val requestedSeconds: Int,
        val effectiveSeconds: Int,
        val fallbackReason: String? = null,
    ) {
        fun privateText(): String = buildString {
            append("visual=").append(mode.lowercase().replace(Regex("[^a-z0-9_]"), ""))
            append(" req_s=").append(requestedSeconds)
            append(" eff_s=").append(effectiveSeconds)
            fallbackReason?.takeIf { it.matches(Regex("[a-z0-9_]{1,40}")) }?.let {
                append(" fallback=").append(it)
            }
        }
    }

    fun clip(durationMs: Long, startMs: Long, requestedMs: Long = DurationMs): Clip? {
        if (durationMs <= 0) return null
        val target = requestedMs.coerceAtLeast(1_000L)
        val length = minOf(target, durationMs)
        val start = startMs.coerceIn(0, durationMs - length)
        return Clip(start, start + length)
    }

    fun restore(
        choice: Choice?,
        sourceIdentity: String,
        durationMs: Long,
        requestedMs: Long = choice?.requestedMs ?: DurationMs,
    ): Clip? = choice?.takeIf { it.sourceIdentity == sourceIdentity && it.durationMs == durationMs }
        ?.let { clip(durationMs, it.startMs, requestedMs) }

    /** Selected music-video clips must have the exact requested interval, never the full video. */
    fun videoClip(durationMs: Long, requestedMs: Long, manualStartMs: Long? = null): Clip? {
        if (requestedMs !in DurationOption.entries.map { it.ms } || durationMs <= requestedMs) return null
        val max = durationMs - requestedMs
        val start = manualStartMs?.coerceIn(0L, max) ?: (max / 2L)
        return Clip(start, start + requestedMs)
    }

    /** Inspect only decoded centre pixels; black letterboxing is not scene evidence. */
    fun darkScene(pixels: IntArray, width: Int, height: Int): Boolean {
        if (width < 4 || height < 4 || pixels.size != width * height) return false
        var dark = 0
        var total = 0
        for (y in height / 4 until height * 3 / 4) for (x in width / 4 until width * 3 / 4) {
            val pixel = pixels[y * width + x]
            val light = .2126 * (pixel ushr 16 and 255) + .7152 * (pixel ushr 8 and 255) + .0722 * (pixel and 255)
            if (light < 20.0) dark++
            total++
        }
        return total > 0 && dark * 100L >= total * 95L
    }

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

    /**
     * Candidate segments are measured within the middle [0.30*D, 0.70*D] whenever the full
     * requested length [requestedMs] fits inside that span (maxStart = min(0.70*D - L, D - L)).
     * If the middle 40% span is shorter than L, searches a centered bounded range without
     * claiming full 30-70% containment. No inferred scene with missing/black/static samples.
     */
    fun automatic(durationMs: Long, frames: Collection<Frame>, requestedMs: Long = DurationMs): Clip? {
        if (durationMs <= 0) return null
        val length = minOf(requestedMs.coerceAtLeast(1_000L), durationMs)
        if (durationMs <= length) return clip(durationMs, 0, length)
        val sorted = frames.filter { it.positionMs in 0..durationMs }.distinctBy { it.positionMs }.sortedBy { it.positionMs }
        if (sorted.isEmpty()) return null
        val midFirst = (durationMs * .30).toLong()
        val midMaxStart = minOf((durationMs * .70).toLong() - length, durationMs - length)
        val (first, last) = if (midFirst <= midMaxStart) {
            midFirst to midMaxStart
        } else {
            val centered = ((durationMs - length) / 2L).coerceIn(0L, durationMs - length)
            val margin = ((durationMs - length) / 4L).coerceAtLeast(0L)
            (centered - margin).coerceAtLeast(0L) to (centered + margin).coerceAtMost(durationMs - length)
        }
        if (first > last) return null
        val starts = (listOf(first, last, (first + last) / 2L) + sorted.map { it.positionMs })
            .distinct().filter { it in first..last }
        return starts.mapNotNull { start ->
            val clip = clip(durationMs, start, length) ?: return@mapNotNull null
            val seen = sorted.filter { it.positionMs in clip.startMs..clip.endMs }
            if (seen.size < 4 || seen.first().positionMs - start > 1_650 ||
                clip.endMs - seen.last().positionMs > 1_650 ||
                seen.zipWithNext().any { (a, b) -> b.positionMs - a.positionMs > 2_000 }) return@mapNotNull null
            if (seen.any { it.light !in 0.12..0.88 || it.contrast < .035 }) return@mapNotNull null
            val movement = seen.drop(1).mapNotNull { it.movement }
            if (movement.size < 3 || movement.any { it > .42 } || movement.average() < .025) return@mapNotNull null
            clip to (movement.average() - abs(seen.map { it.light }.average() - .52) * .15)
        }.maxByOrNull { it.second }?.first
    }
}
