package com.mochyy.mochymusic.playback.dj

import android.os.SystemClock
import com.mochyy.mochymusic.playback.queues.Queue
import java.util.WeakHashMap

/** Only the actual queue chosen by Lyra can claim its one response; no second speech player. */
internal object LyraSpeechRequests {
    private val pending = WeakHashMap<Queue,LyraSpeechKind>()
    private var activeQueue: Queue? = null
    private var activeKind: LyraSpeechKind? = null
    private var id: String? = null
    private var until = 0L
    @Synchronized fun register(queue: Queue, kind: LyraSpeechKind) { pending[queue] = kind }
    @Synchronized fun registered(queue: Queue): Boolean = pending.containsKey(queue)
    @Synchronized fun begin(queue: Queue) {
        activeKind = pending.remove(queue)
        activeQueue = if (activeKind != null) queue else null
        id = queue.preloadItem?.id ?: queue.firstSongId
        until = SystemClock.elapsedRealtime() + 35_000L
    }
    @Synchronized fun resolve(queue: Queue, first: String?) {
        if (activeQueue === queue && (queue.preloadItem == null || id == null)) id = first
    }
    @Synchronized fun peek(mediaId: String?): LyraSpeechKind? =
        activeKind?.takeIf { mediaId != null && id == mediaId && SystemClock.elapsedRealtime() <= until }
    @Synchronized fun consume(mediaId: String?) {
        if (peek(mediaId) != null) { activeKind = null; activeQueue = null; id = null }
    }
}
