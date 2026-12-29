package com.mochyy.mochymusic.ui.player.video

/** One bounded budget per actual playback occurrence and explicit visual selection.
 * UI visibility, buffering, quality changes and rendered frames never replenish it. */
internal class VisualSourceLease {
    private var renewed = false
    private var sameSourceRetries = 0
    var exhausted = false
        private set

    fun claimRenewal(confirmedInvalid: Boolean): Boolean {
        if (!confirmedInvalid || renewed || exhausted) return false
        renewed = true
        return true
    }

    fun claimSameSourceRetry(): Boolean {
        if (exhausted || sameSourceRetries >= 3) return false
        sameSourceRetries++
        return true
    }

    fun exhaust() { exhausted = true }
}

internal class VisualSourceLeases(private val capacity: Int = 12) {
    private val entries = LinkedHashMap<VisualPlaybackKey, VisualSourceLease>(capacity, 0.75f, true)
    fun get(key: VisualPlaybackKey): VisualSourceLease {
        val result = entries.getOrPut(key) { VisualSourceLease() }
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return result
    }
}
