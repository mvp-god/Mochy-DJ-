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
        private enum class State { DISPATCHED, READY, AUDIBLE, DISCARDED, CANCELLED_AFTER_SEND }

        private var nextToken = 0L
        private val dispatchedEvents = ArrayDeque<String>()
        private val states = LinkedHashMap<Long, State>()
        private var dispatchedRequests = 0L
        private var dispatchedUtf8Bytes = 0L
        private var lastDispatchedUtf8Bytes = 0
        private var readyCount = 0L
        private var audibleCount = 0L
        private var discardedCount = 0L
        private var cancelledBeforeSendCount = 0L
        private var cancelledAfterSendCount = 0L
        private var duplicateBlockedCount = 0L

        @Synchronized
        fun canDispatchEvent(eventKey: String?): Boolean {
            if (eventKey.isNullOrBlank()) return true
            if (eventKey in dispatchedEvents) {
                duplicateBlockedCount++
                return false
            }
            return true
        }

        @Synchronized
        fun recordCancelledBeforeSend() {
            cancelledBeforeSendCount++
        }

        @Synchronized
        fun recordDispatched(eventKey: String?, spokenPayload: String): Long {
            if (!eventKey.isNullOrBlank() && eventKey !in dispatchedEvents) {
                dispatchedEvents.addLast(eventKey)
                while (dispatchedEvents.size > maxActiveEvents) dispatchedEvents.removeFirst()
            }
            val utf8 = spokenPayload.toByteArray(Charsets.UTF_8).size
            val token = ++nextToken
            dispatchedRequests++
            dispatchedUtf8Bytes += utf8
            lastDispatchedUtf8Bytes = utf8
            states[token] = State.DISPATCHED
            while (states.size > maxActiveEvents * 2) {
                val eldest = states.keys.firstOrNull() ?: break
                states.remove(eldest)
            }
            return token
        }

        @Synchronized
        fun recordReady(token: Long) {
            if (token <= 0L) return
            if (states[token] == State.DISPATCHED) {
                states[token] = State.READY
                readyCount++
            }
        }

        @Synchronized
        fun recordAudible(token: Long) {
            if (token <= 0L) return
            val current = states[token]
            if (current == State.DISPATCHED || current == State.READY) {
                if (current == State.DISPATCHED) readyCount++
                states[token] = State.AUDIBLE
                audibleCount++
            }
        }

        @Synchronized
        fun recordAborted(token: Long) {
            if (token <= 0L) {
                cancelledBeforeSendCount++
                return
            }
            when (states[token]) {
                State.DISPATCHED -> {
                    states[token] = State.CANCELLED_AFTER_SEND
                    cancelledAfterSendCount++
                }
                State.READY -> {
                    states[token] = State.DISCARDED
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
            dispatchedEvents.clear()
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
