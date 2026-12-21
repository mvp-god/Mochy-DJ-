package com.mochyy.mochymusic.crossmix

/** Fixed-size, process-local counters; only updated on entry/exit, no sampling thread. */
internal data class QoreNativeAnalysisSnapshot(
    val started: Long, val active: Int, val completed: Long, val interrupted: Long, val wallMs: Long,
)

internal class QoreNativeAnalysisCounter {
    private var started = 0L
    private var active = 0
    private var completed = 0L
    private var interrupted = 0L
    private var wallMs = 0L

    @Synchronized fun begin() { started++; active++ }

    @Synchronized fun end(elapsed: Long, success: Boolean) {
        check(active > 0)
        active--
        if (success) completed++ else interrupted++
        wallMs += elapsed.coerceAtLeast(0L)
    }

    @Synchronized fun snapshot() = QoreNativeAnalysisSnapshot(started, active, completed, interrupted, wallMs)
}

internal object QoreNativeAnalysisDiagnostics {
    private val counter = QoreNativeAnalysisCounter()
    fun begin() = counter.begin()
    fun end(elapsed: Long, success: Boolean) = counter.end(elapsed, success)
    fun snapshot() = counter.snapshot()
}
