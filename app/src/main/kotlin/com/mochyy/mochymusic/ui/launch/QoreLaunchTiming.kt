package com.mochyy.mochymusic.ui.launch

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver

/** Keeps stale draw callbacks from a previous Activity from replacing the current measurement. */
internal class QoreFirstDrawClock {
    @Volatile var firstFrameMs: Long? = null
        private set
    private var generation = 0L
    private var startedAt = 0L

    @Synchronized fun begin(nowMs: Long): Long {
        startedAt = nowMs
        firstFrameMs = null
        return ++generation
    }

    @Synchronized fun record(token: Long, nowMs: Long) {
        if (token == generation && firstFrameMs == null && nowMs >= startedAt) {
            firstFrameMs = nowMs - startedAt
        }
    }
}

/** Last MainActivity onCreate-to-first-decor-draw time; not process launch or full content draw. */
internal object QoreLaunchTiming {
    private val clock = QoreFirstDrawClock()
    val firstFrameMs: Long? get() = clock.firstFrameMs

    fun begin(): Long = clock.begin(SystemClock.elapsedRealtime())

    fun observeFirstDraw(view: View, token: Long) {
        val observer = view.viewTreeObserver
        if (!observer.isAlive) return
        val listener = object : ViewTreeObserver.OnDrawListener {
            private var recorded = false
            override fun onDraw() {
                if (recorded) return
                recorded = true
                clock.record(token, SystemClock.elapsedRealtime())
                // Android prohibits mutation of the draw-listener list from onDraw.
                view.post { if (observer.isAlive) observer.removeOnDrawListener(this) }
            }
        }
        observer.addOnDrawListener(listener)
    }
}
