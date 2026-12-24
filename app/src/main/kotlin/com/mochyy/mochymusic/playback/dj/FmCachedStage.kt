package com.mochyy.mochymusic.playback.dj

/** One upcoming exact-identity clip, never a persistent speculative library. */
internal class FmCachedStage {
    data class Clip(val bytes: ByteArray, val cloud: Boolean)
    private data class Entry(val key: String, val clip: Clip, val until: Long)
    private var entry: Entry? = null
    private var epoch = 0L

    @Synchronized fun begin(): Long {
        entry = null
        return ++epoch
    }

    @Synchronized fun put(key: String, bytes: ByteArray, now: Long, cloud: Boolean = false, token: Long = epoch) {
        if (token != epoch) return
        entry = bytes.takeIf { it.size in 4..MaxBytes }?.let { Entry(key, Clip(it, cloud), now + LifetimeMs) }
    }

    @Synchronized fun takeClip(key: String, now: Long): Clip? {
        val value = entry ?: return null
        if (now !in (value.until - LifetimeMs)..value.until) {
            entry = null
            return null
        }
        // An unrelated periodic message must not evict the next-song voice.
        if (value.key != key) return null
        entry = null
        return value.clip
    }

    fun take(key: String, now: Long): ByteArray? = takeClip(key, now)?.bytes

    @Synchronized fun clear() {
        entry = null
        epoch++
    }

    companion object {
        const val MaxBytes = 512 * 1024
        const val LifetimeMs = 90_000L
        fun mayStage(announced: Boolean, everySong: Boolean, remainingMs: Long, optionalAllowed: Boolean) =
            announced && everySong && optionalAllowed && remainingMs in 1L..60_000L

        // Only a long, confirmed runway may spend one speculative cloud request.
        fun mayRequest(mode: String, remainingMs: Long, optionalAllowed: Boolean, unmetered: Boolean) =
            mode == "auto" && optionalAllowed && unmetered && remainingMs in 35_000L..60_000L
    }
}
