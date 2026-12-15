package com.mochyy.mochymusic.playback.dj

/** At most one exact-cache hit is staged in memory. Never synthesizes remotely. */
internal class FmCachedStage {
    private data class Clip(val key: String,val bytes: ByteArray,val until: Long)
    private var clip: Clip?=null
    fun put(key: String, bytes: ByteArray, now: Long) {
        clip=bytes.takeIf { it.size in 4..MaxBytes }?.let { Clip(key,it,now+90_000L) }
    }
    fun take(key: String, now: Long): ByteArray? {
        val c=clip ?: return null
        clip=null
        return c.bytes.takeIf { c.key==key && now in (c.until-90_000L)..c.until }
    }
    fun clear() { clip=null }
    companion object {
        const val MaxBytes=512*1024
        fun mayStage(announced: Boolean, everySong: Boolean, remainingMs: Long, optionalAllowed: Boolean) =
            announced && everySong && optionalAllowed && remainingMs in 1L..60_000L
    }
}
