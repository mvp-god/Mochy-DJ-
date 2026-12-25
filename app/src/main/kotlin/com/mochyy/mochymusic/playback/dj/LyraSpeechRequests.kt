package com.mochyy.mochymusic.playback.dj

import android.os.SystemClock
import com.mochyy.mochymusic.playback.queues.Queue
import java.util.WeakHashMap

/** Only the actual queue chosen by Lyra can claim its one response; no second speech player. */
internal object LyraSpeechRequests {
    private data class Request(val kind: LyraSpeechKind, val selectionId: Long?)
    private val pending = WeakHashMap<Queue, Request>()
    private var activeQueue: Queue? = null
    private var activeKind: LyraSpeechKind? = null
    private var activeSelection: Long? = null
    private var id: String? = null
    private var until = 0L
    @Synchronized fun register(queue: Queue, kind: LyraSpeechKind, selectionId: Long? = null) {
        pending[queue] = Request(kind, selectionId)
    }
    @Synchronized fun registered(queue: Queue): Boolean = pending.containsKey(queue)
    @Synchronized fun pendingSelection(queue: Queue): Long? = pending[queue]?.selectionId
    @Synchronized fun discard(queue: Queue) { pending.remove(queue) }
    @Synchronized fun begin(queue: Queue): Long? {
        val request = pending.remove(queue)
        activeKind = request?.kind
        activeSelection = request?.selectionId
        activeQueue = if (activeKind != null) queue else null
        id = queue.preloadItem?.id ?: queue.firstSongId
        until = SystemClock.elapsedRealtime() + 60_000L
        return activeSelection
    }
    @Synchronized fun selection(mediaId: String?): Long? = activeSelection.takeIf { peek(mediaId) != null }
    @Synchronized fun resolve(queue: Queue, first: String?) {
        if (activeQueue === queue && (queue.preloadItem == null || id == null)) id = first
    }
    @Synchronized fun peek(mediaId: String?): LyraSpeechKind? =
        activeKind?.takeIf { mediaId != null && id == mediaId && (activeSelection != null || SystemClock.elapsedRealtime() <= until) }
    @Synchronized fun consume(mediaId: String?) {
        if (peek(mediaId) != null) { activeKind = null; activeQueue = null; activeSelection = null; id = null }
    }
}
