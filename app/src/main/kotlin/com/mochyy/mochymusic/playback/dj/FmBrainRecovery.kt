package com.mochyy.mochymusic.playback.dj

/** Verify release after transport handoff, not just the first volume write. */
internal class FmVolumeRecovery {
    private var ducked = false
    private var pending = false
    private var settleUntil = 0L
    fun changed(multiplier: Float) {
        if (multiplier < 1f) { ducked = true; pending = true; settleUntil = 0L }
        else if (ducked) { ducked = false; pending = true; settleUntil = 0L }
    }
    fun shouldCheck() = pending
    fun blocked() { if (pending) settleUntil = 0L }
    fun verified(now: Long, multiplier: Float) {
        if (!pending || multiplier < 1f) return
        if (settleUntil == 0L) settleUntil = now + 1500L
        else if (now >= settleUntil) { pending = false; settleUntil = 0L }
    }
    fun clear() { ducked = false; pending = false; settleUntil = 0L }
}

internal object FmVoiceModelPolicy {
    // Explicit existing paid choice is respected; never auto-upgrade legacy or unknown IDs.
    fun cloudModel(saved: String?): String? = when (saved?.trim()?.lowercase(java.util.Locale.ROOT)) {
        null, "", "s3-pro-free" -> "s3-pro-free"
        "s3-pro" -> "s3-pro"
        else -> null
    }
    fun reuseFragments(count: Int, allCached: Boolean) = count > 1 && allCached
}

internal class FmContinuity {
    private var previousArtist: String? = null
    private var previousGenre: String? = null
    private var previousId: String? = null
    private var count = 0
    private fun clean(v: String?) = com.mochyy.mochymusic.utils.MusicKnowledge.clean(v,80)
    fun prefix(trackId: String, artistId: String?, genre: String?): String? {
        if (previousId == null || previousId == trackId || count % 3 != 0) return null
        val g = clean(genre)
        return when {
            !artistId.isNullOrBlank() && artistId == previousArtist -> "Continuamos con otra canción del mismo artista"
            g != null && g.equals(previousGenre,true) -> "Seguimos en nuestra selección de $g. Ahora suena"
            else -> null
        }
    }
    fun consumed(trackId: String, artistId: String?, genre: String?) {
        previousId = trackId; previousArtist = artistId; previousGenre = clean(genre); count++
    }
    fun reset() { previousId=null; previousArtist=null; previousGenre=null; count=0 }
}

/** A prepared announcement must still belong to the same entry and transport. */
internal data class FmSpeechPlan(val entry: String, val generation: Long, val transport: Long,
                                val createdAt: Long, val kinds: List<FmIntervention>) {
    fun valid(entry: String?, generation: Long, transport: Long, now: Long): Boolean =
        this.entry == entry && this.generation == generation && this.transport == transport &&
            now >= createdAt && now-createdAt <= 45_000L
}
