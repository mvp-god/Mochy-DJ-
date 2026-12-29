package com.mochyy.mochymusic.crossmix

import java.security.MessageDigest

/** Shared, pure policy for the existing analysis pipeline. No player, model or network work here. */
internal object NativeAnalysisPolicy {
    const val HeadMs = 150_000L
    const val MaxTrackMs = 900_000L
    private const val CoverageToleranceMs = 1_000L

    /** A stable source cache key, not an expiring HTTPS URL, identifies streamed audio. Local URI changes matter. */
    fun sourceFingerprint(mediaId: String, cacheKey: String?, uri: String): String {
        val key = cacheKey?.takeIf { it.isNotBlank() } ?: mediaId
        val source = when {
            uri.startsWith("content:") || uri.startsWith("file:") -> uri
            cacheKey.isNullOrBlank() && uri != mediaId -> uri
            else -> ""
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${key.length}:$key$source".toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return String(CharArray(digest.size * 2) { index ->
            val byte = digest[index / 2].toInt() and 255
            hex[if (index % 2 == 0) byte ushr 4 else byte and 15]
        })
    }

    fun usable(analysis: TrackAnalysis?, wholeTrack: Boolean): Boolean =
        analysis != null && (analysis.complete ||
            analysis.analyzedMs >= (if (wholeTrack) MaxTrackMs else HeadMs) - CoverageToleranceMs)

    fun preferExisting(existing: TrackAnalysis?, candidate: TrackAnalysis): Boolean =
        existing != null && (existing.complete && !candidate.complete ||
            existing.complete == candidate.complete && existing.analyzedMs > candidate.analyzedMs)

    /** Full structure can be retained even when the rhythm was recovered from a shorter,
     * independently observed contiguous head. The beat array itself bounds rhythm coverage. */
    fun mergeEvidence(existing: TrackAnalysis?, candidate: TrackAnalysis): TrackAnalysis {
        if (existing == null) return candidate
        val structural = if (preferExisting(existing, candidate)) existing else candidate
        val rhythm = when {
            existing.isBeatReliable && !candidate.isBeatReliable -> existing
            candidate.isBeatReliable && !existing.isBeatReliable -> candidate
            existing.isBeatReliable && candidate.isBeatReliable -> {
                val disagree = kotlin.math.abs(existing.bpm!! - candidate.bpm!!) > existing.bpm * .04f
                if (disagree && existing.queenMaryRhythm != candidate.queenMaryRhythm)
                    if (existing.queenMaryRhythm) existing else candidate
                else if (existing.beatsMs.last() > candidate.beatsMs.last()) existing else candidate
            }
            else -> structural
        }
        val reviewed = existing.queenMaryReviewed || candidate.queenMaryReviewed
        if (rhythm === structural && structural.queenMaryReviewed == reviewed) return structural
        return structural.copy(bpm = rhythm.bpm, bpmConfidence = rhythm.bpmConfidence,
            beatsMs = rhythm.beatsMs, barBeats = rhythm.barBeats, sectionBars = rhythm.sectionBars,
            queenMaryRhythm = rhythm.queenMaryRhythm, queenMaryReviewed = reviewed)
    }

    fun rhythmUsable(analysis: TrackAnalysis?, wholeTrack: Boolean, required: Boolean): Boolean =
        usable(analysis, wholeTrack) && (!required || analysis?.isBeatReliable == true)

    const val EarlyRhythmHeadMs = 20_000L
    const val MaxRhythmHeadMs = 60_000L
    const val PlaybackHeadMs = 30_000L
    const val MinPlaybackHeadMs = 15_000L
    fun rhythmHeadReady(analysis: TrackAnalysis?): Boolean =
        analysis != null && analysis.isBeatReliable && analysis.queenMaryReviewed && analysis.analyzedMs >= MinPlaybackHeadMs

    /** Structured diagnostic reason for why a deck's BPM/phase grid is ready or missing. */
    fun diagnoseDeckRhythm(
        analysis: TrackAnalysis?,
        failure: String?,
        isExperimentalDirect: Boolean,
        queued: Boolean = false,
    ): String {
        if (isExperimentalDirect) return "direct_only_provider"
        if (analysis?.isBeatReliable == true) return "ready"
        val err = failure?.lowercase().orEmpty()
        return when {
            err.contains("timeout") -> "timeout"
            err.contains("budget") -> "budget_paused"
            err.contains("cooldown") -> "retry_cooldown"
            err.contains("queue") -> "queue_full"
            err.contains("low confidence") || err.contains("not reliable") -> "low_confidence"
            err.contains("insufficient") || err.contains("coverage") -> "insufficient_coverage"
            err.contains("failed") || err.contains("unavailable") || err.contains("local config") -> "source_unavailable"
            queued -> "queued"
            analysis != null && analysis.analyzedMs < MinPlaybackHeadMs -> "insufficient_coverage"
            analysis != null && !analysis.queenMaryReviewed -> "stale_cache"
            analysis != null -> "low_confidence"
            else -> "no_pcm"
        }
    }

    fun playbackWindowValid(count: Int, rate: Int, startMs: Long): Boolean =
        rate in 8_000..192_000 && startMs == 0L &&
            count.toLong() * 1000 / rate in MinPlaybackHeadMs..PlaybackHeadMs

    fun wholeStream(reachedEnd: Boolean, durationUs: Long, lastUs: Long): Boolean =
        reachedEnd && lastUs >= 0 && (durationUs <= 0 || lastUs >= durationUs - 3_000_000L)

    /** A non-urgent analysis never overrides the shared playback budget or voice's reservation. */
    fun allowed(optionalBudget: Boolean, explicitBudget: Boolean, explicit: Boolean,
                speechBusy: Boolean, settingsOpen: Boolean, memorySafe: Boolean): Boolean =
        memorySafe && if (explicit) explicitBudget else optionalBudget && !speechBusy && !settingsOpen

    /** Unknown/uncovered windows must never be mistaken for observed silence.
     * True means the full requested window was measured at a very low absolute level.
     * False is strong estimated vocal presence (not a stem classifier). Ordinary music is unknown.
     */
    fun quietWindow(analysis: TrackAnalysis?, startMs: Long, endMs: Long): Boolean? {
        if (analysis == null || startMs < 0 || endMs <= startMs || endMs > analysis.analyzedMs) return null
        val first = startMs / 1000
        val last = (endMs - 1) / 1000
        val rms = analysis.peakRms
        val voice = analysis.vocal
        if (last >= rms.size || last >= voice.size || last >= Int.MAX_VALUE || last - first > 120) return null
        var allQuiet = true
        var vocal = false
        for (second in first.toInt()..last.toInt()) {
            val level = rms[second]
            val guess = voice[second]
            if (!level.isFinite() || level !in 0f..1f || !guess.isFinite() || guess !in 0f..1f) return null
            if (level > 0.004f) allQuiet = false
            if (level >= 0.02f && guess >= 0.7f) vocal = true
        }
        return when {
            allQuiet -> true
            vocal -> false
            else -> null
        }
    }

    fun boundedFadeMs(preferredMs: Double, availableMs: Long): Double =
        if (availableMs > 0) preferredMs.coerceIn(1.0, availableMs.toDouble()) else preferredMs.coerceAtLeast(1.0)
}

/** One bounded lease per source, joining head/whole requests. The final interested consumer owns cancellation. */
internal class NativeAnalysisRequests<T>(private val capacity: Int = 4) {
    internal class Demand(whole: Boolean, editor: Boolean, rhythm: Boolean = false) {
        @Volatile var wholeTrack = whole
            private set
        @Volatile var forEditor = editor
            private set
        @Volatile var rhythmRequired = rhythm
            private set
        @Volatile var executedRhythm: Boolean? = null
        @Volatile var executedWhole: Boolean? = null
        @Volatile var executedEditor: Boolean? = null
        fun update(whole: Boolean, editor: Boolean, rhythm: Boolean) {
            rhythmRequired = rhythm
            wholeTrack = whole
            forEditor = editor
        }
    }

    class Lease<T> internal constructor(
        val key: String, val demand: Demand, val work: T, val joined: Boolean,
        internal val wantsWhole: Boolean, internal val wantsEditor: Boolean, internal val wantsRhythm: Boolean,
    ) {
        internal var released = false
    }
    private class Entry<T>(
        val demand: Demand, val work: T,
        var waiters: Int = 1, var wholeWaiters: Int, var editorWaiters: Int, var rhythmWaiters: Int,
    )
    private val entries = mutableMapOf<String, Entry<T>>()

    @Synchronized fun acquire(key: String, whole: Boolean, editor: Boolean, rhythm: Boolean = false, create: (Demand) -> T): Lease<T>? {
        val prior = entries[key]
        if (prior != null) {
            prior.waiters++
            if (whole) prior.wholeWaiters++
            if (editor) prior.editorWaiters++
            if (rhythm) prior.rhythmWaiters++
            prior.demand.update(prior.wholeWaiters > 0, prior.editorWaiters > 0, prior.rhythmWaiters > 0)
            return Lease(key, prior.demand, prior.work, true, whole, editor, rhythm)
        }
        if (entries.size >= capacity) return null
        val demand = Demand(whole, editor, rhythm)
        val work = create(demand)
        entries[key] = Entry(demand, work, wholeWaiters = if (whole) 1 else 0, editorWaiters = if (editor) 1 else 0, rhythmWaiters = if (rhythm) 1 else 0)
        return Lease(key, demand, work, false, whole, editor, rhythm)
    }

    /** Returns the work to cancel only when no other caller is waiting for this exact demand. */
    @Synchronized fun release(lease: Lease<T>): T? {
        if (lease.released) return null
        lease.released = true
        val current = entries[lease.key] ?: return null
        if (current.demand !== lease.demand) return null
        if (lease.wantsWhole) current.wholeWaiters--
        if (lease.wantsEditor) current.editorWaiters--
        if (lease.wantsRhythm) current.rhythmWaiters--
        if (--current.waiters != 0) {
            // The editor's privilege must not survive its own cancellation.
            current.demand.update(current.wholeWaiters > 0, current.editorWaiters > 0, current.rhythmWaiters > 0)
            return null
        }
        entries.remove(lease.key)
        return current.work
    }

    @Synchronized fun finished(key: String, demand: Demand) {
        if (entries[key]?.demand === demand) entries.remove(key)
    }

    @Synchronized fun isActive(key: String): Boolean = entries.containsKey(key)
}

/** Short process-local retry suppression only after actual interrupted work. Never persisted, and
 * never prevents a manually opened editor or a cache hit from serving the same source. */
internal class NativeAnalysisRetryGate(
    private val capacity: Int = 64,
    private val cooldownMs: Long = 12_000L,
) {
    private val interrupted = LinkedHashMap<String, Long>()

    @Synchronized fun interrupted(key: String, now: Long) {
        interrupted.remove(key)
        interrupted[key] = now
        if (interrupted.size > capacity) interrupted.remove(interrupted.entries.first().key)
    }

    @Synchronized fun allows(key: String, now: Long, explicit: Boolean): Boolean {
        if (explicit) return true
        val previous = interrupted[key] ?: return true
        if (now < previous || now - previous >= cooldownMs) {
            interrupted.remove(key)
            return true
        }
        return false
    }

    @Synchronized fun remainingCooldownMs(key: String, now: Long, explicit: Boolean = false): Long {
        if (explicit) return 0L
        val previous = interrupted[key] ?: return 0L
        if (now < previous) {
            interrupted.remove(key)
            return 0L
        }
        val elapsed = now - previous
        return if (elapsed >= cooldownMs) {
            interrupted.remove(key)
            0L
        } else cooldownMs - elapsed
    }

    @Synchronized fun completed(key: String) { interrupted.remove(key) }
}

/** Bounded low-quality recovery, keyed by source identity. Never loop on an unmetered source. */
internal class NativeRhythmRetryGate(private val capacity: Int = 128, private val intervalMs: Long = 10 * 60_000L) {
    private data class Attempt(val time: Long, val count: Int)
    private val attempts = LinkedHashMap<String, Attempt>()
    @Synchronized fun allows(key: String, now: Long): Boolean {
        val previous = attempts[key] ?: return true
        return previous.count < 2 && (now < previous.time || now - previous.time >= intervalMs)
    }
    @Synchronized fun begin(key: String, now: Long) {
        val count = (attempts.remove(key)?.count ?: 0) + 1
        attempts[key] = Attempt(now, count)
        if (attempts.size > capacity) attempts.remove(attempts.entries.first().key)
    }
    @Synchronized fun recovered(key: String) { attempts.remove(key) }
}
