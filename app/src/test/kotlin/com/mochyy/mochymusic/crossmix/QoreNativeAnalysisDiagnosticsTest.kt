package com.mochyy.mochymusic.crossmix

import org.junit.Assert.*
import org.junit.Test

class QoreNativeAnalysisDiagnosticsTest {
    @Test fun independentCountsForConcurrentNativeDecodes() {
        val counter = QoreNativeAnalysisCounter()
        counter.begin()
        counter.begin()
        assertEquals(QoreNativeAnalysisSnapshot(2, 2, 0, 0, 0), counter.snapshot())
        counter.end(500, true)
        assertEquals(QoreNativeAnalysisSnapshot(2, 1, 1, 0, 500), counter.snapshot())
        counter.end(250, false)
        assertEquals(QoreNativeAnalysisSnapshot(2, 0, 1, 1, 750), counter.snapshot())
    }

    @Test fun counterDoesNotRecordNegativeWallTime() {
        val counter = QoreNativeAnalysisCounter()
        counter.begin()
        counter.end(-1, false)
        assertEquals(QoreNativeAnalysisSnapshot(1, 0, 0, 1, 0), counter.snapshot())
    }
}
