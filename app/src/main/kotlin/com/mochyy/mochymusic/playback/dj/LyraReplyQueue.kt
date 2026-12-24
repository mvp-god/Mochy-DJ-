package com.mochyy.mochymusic.playback.dj

/** Bounded, service-owned explicit replies. No user query is persisted or queued forever. */
internal class LyraReplyQueue {
    data class Reply(val id: Long, val text: String, val expires: Long,
                     val attempts: Int = 0, val retryAt: Long = 0)
    private val pending = ArrayDeque<Reply>()
    private var sequence = 0L
    private var lastSpoken: Pair<String, Long>? = null

    fun offer(text: String, now: Long): Boolean {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(300)
        expire(now)
        if (clean.isBlank() || pending.any { it.text == clean } ||
            lastSpoken?.let { it.first == clean && now - it.second in 0..2000L } == true) return false
        if (pending.size >= 6) pending.removeFirst()
        pending.addLast(Reply(++sequence, clean, now + 60_000L))
        return true
    }

    private fun expire(now: Long) { pending.removeAll { now >= it.expires } }
    fun next(now: Long): Reply? {
        expire(now)
        return pending.firstOrNull { now >= it.retryAt }
    }
    fun hasPending(now: Long): Boolean { expire(now); return pending.isNotEmpty() }
    fun complete(reply: Reply, now: Long) {
        pending.removeAll { it.id == reply.id }
        lastSpoken = reply.text to now
    }
    fun fail(reply: Reply, now: Long, providerRetryAt: Long?, attempted: Boolean) {
        val original = pending.firstOrNull { it.id == reply.id } ?: return
        pending.removeAll { it.id == reply.id }
        val attempts = original.attempts + if (attempted) 1 else 0
        val after = maxOf(now + 2000L, providerRetryAt ?: 0)
        if (attempts < 3 && after < original.expires)
            pending.addFirst(original.copy(attempts = attempts, retryAt = after))
    }
    fun clear() { pending.clear(); lastSpoken = null }
}
