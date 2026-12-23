package com.mochyy.mochymusic.crossmix

/** Fixed-size, process-local counters; only updated on entry/exit, no sampling thread. */
internal data class QoreNativeAnalysisSnapshot(
    val started: Long, val active: Int, val completed: Long, val interrupted: Long, val wallMs: Long,
    val memoryHits: Long = 0, val diskHits: Long = 0, val joined: Long = 0,
    val policySkips: Long = 0, val queueDrops: Long = 0, val retrySkips: Long = 0,
)

internal class QoreNativeAnalysisCounter {
    private var started = 0L
    private var active = 0
    private var completed = 0L
    private var interrupted = 0L
    private var wallMs = 0L
    private var memoryHits = 0L
    private var diskHits = 0L
    private var joined = 0L
    private var policySkips = 0L
    private var queueDrops = 0L
    private var retrySkips = 0L

    @Synchronized fun cacheHit(disk: Boolean) { if (disk) diskHits++ else memoryHits++ }
    @Synchronized fun joined() { joined++ }
    @Synchronized fun policySkip() { policySkips++ }
    @Synchronized fun queueDrop() { queueDrops++ }
    @Synchronized fun retrySkip() { retrySkips++ }

    @Synchronized fun begin() { started++; active++ }

    @Synchronized fun end(elapsed: Long, success: Boolean) {
        check(active > 0)
        active--
        if (success) completed++ else interrupted++
        wallMs += elapsed.coerceAtLeast(0L)
    }

    @Synchronized fun snapshot() = QoreNativeAnalysisSnapshot(started, active, completed, interrupted, wallMs, memoryHits, diskHits, joined, policySkips, queueDrops, retrySkips)
}

internal object QoreNativeAnalysisDiagnostics {
    private val counter = QoreNativeAnalysisCounter()
    fun begin() = counter.begin()
    fun end(elapsed: Long, success: Boolean) = counter.end(elapsed, success)
    fun cacheHit(disk: Boolean) = counter.cacheHit(disk)
    fun joined() = counter.joined()
    fun policySkip() = counter.policySkip()
    fun queueDrop() = counter.queueDrop()
    fun retrySkip() = counter.retrySkip()
    fun snapshot() = counter.snapshot()
}
