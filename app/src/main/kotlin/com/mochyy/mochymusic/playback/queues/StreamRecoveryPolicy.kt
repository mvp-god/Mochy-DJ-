package com.mochyy.mochymusic.playback.queues

internal object StreamRecoveryPolicy {
    const val MaxConsecutiveFailures = 5
    fun mayAdvance(failures: Int, current: Int, next: Int, count: Int): Boolean =
        failures in 1..MaxConsecutiveFailures && next in 0 until count && current != next
    fun mayContinue(sameDeck: Boolean, sameTrack: Boolean, sameQueue: Boolean, casting: Boolean): Boolean =
        sameDeck && sameTrack && sameQueue && !casting
    fun timeoutSeconds(configured: Int): Long = configured.coerceIn(5,20).toLong()
}
