package com.mochyy.mochymusic.playback.dj
/** Device IDs only live for the current connection. Null is Android default routing. */
internal object SpeechRouteGuard {
    fun matches(expected: Int?, current: Int?): Boolean = expected == current
}
