package com.mochyy.mochymusic.playback.dj

import java.util.Calendar

/**
 * 3.5.9 A4: pure editorial duration, long-title minimal presentation, exact-identity Fish cache
 * eligibility, and privacy-safe UTF-8 dispatch / lifecycle ledger.
 *
 * Stores only counts and opaque event keys — never titles, spoken text, URLs, or API credentials,
 * and never fabricates a provider cost estimate.
 */
internal object LyraFishDispatchPolicy {
    const val CharsPerSecond = 15.0
    const val LongMetadataThresholdChars = 56
    const val PendingStageJoinReserveMs = 1_200L
    const val MinPendingStageJoinMs = 3_500L
    const val MaxPendingStageJoinMs = 13_000L

    private val LeadingCue = Regex("^\\[[a-z ,]{1,48}]\\s*")
    private val UnsafeText = Regex("[\\[\\]{}<>\\p{Cntrl}\\p{Cf}]")
    private val Spaces = Regex("\\s+")

    fun cleanMetadata(raw: String?, limit: Int): String? {
        if (raw.isNullOrBlank() || raw.length > limit) return null
        return raw.replace(UnsafeText, " ").replace(Spaces, " ").trim().takeIf { it.isNotBlank() }
    }

    /** Estimates spoken duration (ms) of the FINAL rendered text including metadata. */
    fun estimateFinalDurationMs(finalText: String): Long {
        val plain = finalText.replace(LeadingCue, "").replace(Spaces, " ").trim()
        if (plain.isEmpty()) return 0L
        return ((plain.length * 1_000.0) / CharsPerSecond).toLong().coerceAtLeast(800L)
    }

    /** Long title/artist pairs skip an extra editorial clause so TTS stays natural without cutting or speeding up. */
    fun isLongMetadata(title: String?, artist: String?): Boolean {
        val cleanTitle = cleanMetadata(title, 250) ?: return false
        val cleanArtist = cleanMetadata(artist, 200).orEmpty()
        return cleanTitle.length + cleanArtist.length > LongMetadataThresholdChars
    }

    /** Natural minimal presentation for long titles, alternating title-first and artist-first deterministically. */
    fun minimalLongTitlePresentation(title: String, artist: String, seed: Int = 0): String {
        val cleanTitle = cleanMetadata(title, 250) ?: "esta pista"
        val cleanArtist = cleanMetadata(artist, 200)
        if (cleanArtist == null) return "Suena $cleanTitle."
        return when (Math.floorMod(seed, 3)) {
            0 -> "Suena $cleanTitle, de $cleanArtist."
            1 -> "$cleanArtist, con $cleanTitle."
            else -> "Ahora, $cleanTitle, de $cleanArtist."
        }
    }

    /** Clock announcements speak only hour and minutes, never extra daypart filler. */
    fun clockHourAndMinutes(cal: Calendar): String {
        val hour12 = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        return LyraVoiceComposer.clock(hour12, cal.get(Calendar.MINUTE))
    }

    /**
     * Auto mode reuses exact-identity persistent cache (model + voice + final text/emotion)
     * whenever editorially eligible; Collect mode online requests fresh synthesis; Offline never uses cloud.
     */
    fun mayReuseExactIdentityCache(cacheMode: String, online: Boolean, ignoreCache: Boolean): Boolean =
        !ignoreCache && LyraCachePolicy.reuse(cacheMode, online)

    /** How long foreground preparation may join an already in-flight confirmed stage job instead of restarting it. */
    fun pendingStageJoinBudgetMs(preparationLimitMs: Long?): Long {
        val base = (preparationLimitMs ?: MaxPendingStageJoinMs) - PendingStageJoinReserveMs
        return base.coerceIn(MinPendingStageJoinMs, MaxPendingStageJoinMs)
    }

    data class LedgerSnapshot(
        val dispatchedRequests: Long = 0L,
        val dispatchedUtf8Bytes: Long = 0L,
        val lastDispatchedUtf8Bytes: Int = 0,
        val readyCount: Long = 0L,
        val audibleCount: Long = 0L,
        val discardedCount: Long = 0L,
        val cancelledBeforeSendCount: Long = 0L,
        val cancelledAfterSendCount: Long = 0L,
        val duplicateBlockedCount: Long = 0L,
    )

    class DispatchLedger(private val maxActiveEvents: Int = 64) {
        private enum class State { RESERVED, DISPATCHED, READY, AUDIBLE, DISCARDED, CANCELLED_BEFORE_SEND, CANCELLED_AFTER_SEND }
        private data class Attempt(val event: String, val identity: String, val part: Int,
            var state: State = State.RESERVED, var sent: Boolean = false)
        private var nextToken = 0L
        private val states = LinkedHashMap<Long, Attempt>()
        private var dispatchedRequests = 0L
        private var dispatchedUtf8Bytes = 0L
        private var lastDispatchedUtf8Bytes = 0
        private var readyCount = 0L
        private var audibleCount = 0L
        private var discardedCount = 0L
        private var cancelledBeforeSendCount = 0L
        private var cancelledAfterSendCount = 0L
        private var duplicateBlockedCount = 0L

        private fun State.active() = this == State.RESERVED || this == State.DISPATCHED || this == State.READY
        private fun digest(raw: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        /** Reserve a logical event/part atomically; a sent failure permits one actual retry. */
        @Synchronized
        fun reserve(eventKey: String?, finalIdentity: String, partIndex: Int = 0): Long? {
            require(partIndex >= 0 && finalIdentity.isNotBlank())
            val identity = digest(finalIdentity)
            val event = if (eventKey.isNullOrBlank()) "preview:${nextToken + 1}" else digest(eventKey)
            val prior = states.values.filter { it.event == event && (it.part == partIndex || it.identity == identity) }
            if (prior.any { it.state.active() || it.state == State.AUDIBLE } || prior.count { it.sent } >= 2) {
                duplicateBlockedCount++
                return null
            }
            // Keep event history together; never evict an in-flight/ready reservation.
            val knownEvents = states.values.map { it.event }.distinct()
            if (event !in knownEvents && knownEvents.size >= maxActiveEvents) {
                val evict = knownEvents.firstOrNull { candidate -> states.values.none { it.event == candidate && it.state.active() } }
                    ?: return null
                states.entries.removeAll { it.value.event == evict }
            }
            // A cancelled unsent attempt needs no further dedup history. Keep a bounded
            // tail for late transport completion callbacks rather than growing without limit.
            if (states.size >= maxActiveEvents * 8) {
                val evict = states.entries.firstOrNull { it.value.state == State.CANCELLED_BEFORE_SEND }
                    ?: return null
                states.remove(evict.key)
            }
            val token = ++nextToken
            states[token] = Attempt(event, identity, partIndex)
            return token
        }

        /** Called by the transport only after the JSON request body has been written. */
        @Synchronized
        fun recordDispatched(token: Long, spokenPayload: String) {
            val attempt = states[token] ?: return
            if (attempt.sent) return
            attempt.sent = true
            val utf8 = spokenPayload.toByteArray(Charsets.UTF_8).size
            dispatchedRequests++
            dispatchedUtf8Bytes += utf8
            lastDispatchedUtf8Bytes = utf8
            if (attempt.state == State.CANCELLED_BEFORE_SEND) {
                cancelledBeforeSendCount--
                cancelledAfterSendCount++
                attempt.state = State.CANCELLED_AFTER_SEND
            } else if (attempt.state == State.RESERVED) attempt.state = State.DISPATCHED
        }

        @Synchronized
        fun recordReady(token: Long) {
            val attempt = states[token] ?: return
            if (attempt.state == State.DISPATCHED) {
                attempt.state = State.READY
                readyCount++
            }
        }

        @Synchronized
        fun recordAudible(token: Long) {
            val attempt = states[token] ?: return
            if (attempt.state == State.DISPATCHED || attempt.state == State.READY) {
                if (attempt.state == State.DISPATCHED) readyCount++
                attempt.state = State.AUDIBLE
                audibleCount++
            }
        }

        @Synchronized
        fun recordAborted(token: Long) {
            val attempt = states[token] ?: return
            when (attempt.state) {
                State.RESERVED -> {
                    attempt.state = State.CANCELLED_BEFORE_SEND
                    cancelledBeforeSendCount++
                }
                State.DISPATCHED -> {
                    attempt.state = State.CANCELLED_AFTER_SEND
                    cancelledAfterSendCount++
                }
                State.READY -> {
                    attempt.state = State.DISCARDED
                    discardedCount++
                }
                else -> Unit
            }
        }

        @Synchronized
        fun snapshot(): LedgerSnapshot = LedgerSnapshot(
            dispatchedRequests = dispatchedRequests,
            dispatchedUtf8Bytes = dispatchedUtf8Bytes,
            lastDispatchedUtf8Bytes = lastDispatchedUtf8Bytes,
            readyCount = readyCount,
            audibleCount = audibleCount,
            discardedCount = discardedCount,
            cancelledBeforeSendCount = cancelledBeforeSendCount,
            cancelledAfterSendCount = cancelledAfterSendCount,
            duplicateBlockedCount = duplicateBlockedCount,
        )

        @Synchronized
        fun resetForTest() {
            nextToken = 0L
            states.clear()
            dispatchedRequests = 0L
            dispatchedUtf8Bytes = 0L
            lastDispatchedUtf8Bytes = 0
            readyCount = 0L
            audibleCount = 0L
            discardedCount = 0L
            cancelledBeforeSendCount = 0L
            cancelledAfterSendCount = 0L
            duplicateBlockedCount = 0L
        }
    }

    val ledger = DispatchLedger()
}
