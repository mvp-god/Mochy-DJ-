package com.mochyy.mochymusic.ui.player

/** One player, a distinct provider alternative when available, and one last retry.
 * The last retry lets extensionless URLs try the other container hint. */
internal object CanvasRecoveryPolicy {
    const val FrameTimeoutMs = 15_000L
    const val MaxLookupRefreshes = 1

    data class Attempt(val url: String, val fallbackMime: Boolean)

    fun attempts(primary: String?, fallback: String?): List<Attempt> {
        val first = primary?.trim()?.takeIf(String::isNotEmpty)
        val second = fallback?.trim()?.takeIf(String::isNotEmpty)
        val candidates = listOfNotNull(
            first?.let { Attempt(it, false) },
            second?.takeIf { it != first }?.let { Attempt(it, true) },
        )
        return candidates + listOfNotNull(candidates.lastOrNull()?.let { it.copy(fallbackMime = !it.fallbackMime) })
    }

    fun canRefreshLookup(refreshes: Int): Boolean = refreshes < MaxLookupRefreshes
}
