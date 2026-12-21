package com.mochyy.mochymusic.utils

import org.junit.Assert.*
import org.junit.Test

class QoreDiagnosticMathTest {
    @Test fun cpuUsesMeasuredElapsedTime() {
        assertEquals(25.0, QoreDiagnosticMath.cpuPercent(100, 400, 1200)!!, 0.001)
    }
    @Test fun cpuCanExceedOneCoreWithoutClamping() {
        assertEquals(180.0, QoreDiagnosticMath.cpuPercent(100, 1900, 1000)!!, 0.001)
    }
    @Test fun cpuAllowsRealIdleAndRejectsInvalidSamples() {
        assertEquals(0.0, QoreDiagnosticMath.cpuPercent(500, 500, 1000)!!, 0.001)
        assertNull(QoreDiagnosticMath.cpuPercent(-1, 500, 1000))
        assertNull(QoreDiagnosticMath.cpuPercent(500, 400, 1000))
        assertNull(QoreDiagnosticMath.cpuPercent(100, 200, 0))
    }
    @Test fun batteryPercentageValidatesScaleAndLevel() {
        assertEquals(50, QoreDiagnosticMath.batteryPercent(750, 1500))
        assertEquals(0, QoreDiagnosticMath.batteryPercent(0, 100))
        assertEquals(100, QoreDiagnosticMath.batteryPercent(100, 100))
        assertNull(QoreDiagnosticMath.batteryPercent(-1, 100))
        assertNull(QoreDiagnosticMath.batteryPercent(101, 100))
        assertNull(QoreDiagnosticMath.batteryPercent(0, 0))
    }
    @Test fun batteryPercentageAvoidsIntegerOverflow() {
        assertEquals(100, QoreDiagnosticMath.batteryPercent(Int.MAX_VALUE, Int.MAX_VALUE))
    }
    @Test fun temperatureIsTenthsOfACelsiusDegreeAndPreservesSignedValues() {
        assertEquals(37.2, QoreDiagnosticMath.batteryCelsius(372)!!, 0.001)
        assertEquals(-5.0, QoreDiagnosticMath.batteryCelsius(-50)!!, 0.001)
        assertNull(QoreDiagnosticMath.batteryCelsius(Int.MIN_VALUE))
    }
    @Test fun batteryCurrentPreservesChargeDischargeAndUnsupported() {
        assertEquals(1000.0, QoreDiagnosticMath.batteryCurrentMa(1_000_000)!!, 0.001)
        assertEquals(-510.2, QoreDiagnosticMath.batteryCurrentMa(-510200)!!, 0.001)
        assertEquals(0.0, QoreDiagnosticMath.batteryCurrentMa(0)!!, 0.001)
        assertNull(QoreDiagnosticMath.batteryCurrentMa(Int.MIN_VALUE))
    }
    @Test fun reportSamplingWindowIsBounded() {
        assertEquals(1_000L, QoreDiagnosticMath.boundedSampleMs(0))
        assertEquals(10_000L, QoreDiagnosticMath.boundedSampleMs(10_000L))
        assertEquals(30_000L, QoreDiagnosticMath.boundedSampleMs(30_000L))
        assertEquals(60_000L, QoreDiagnosticMath.boundedSampleMs(Long.MAX_VALUE))
    }

    @Test fun thermalStatusesAreOnlyAndroidDefinedValues() {
        assertEquals(0, QoreDiagnosticMath.thermalStatus(0))
        assertEquals(6, QoreDiagnosticMath.thermalStatus(6))
        assertNull(QoreDiagnosticMath.thermalStatus(-1))
        assertNull(QoreDiagnosticMath.thermalStatus(7))
    }
}
