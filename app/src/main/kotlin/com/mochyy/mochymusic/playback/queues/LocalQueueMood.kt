package com.mochyy.mochymusic.playback.queues

/** Local batch filters, not claims about global popularity or mood. */
enum class LocalQueueMood(val label: String) {
    ALL("Todo"), KNOWN("Conocidas"), SIMILAR("Similares"), DISCOVER("Por descubrir");
    fun accepts(familiar: Boolean): Boolean = when (this) {
        KNOWN -> familiar
        DISCOVER -> !familiar
        else -> true
    }
}
