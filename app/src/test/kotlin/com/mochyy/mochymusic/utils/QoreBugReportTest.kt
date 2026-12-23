package com.mochyy.mochymusic.utils

import com.mochyy.mochymusic.constants.CrossmixMode
import org.junit.Assert.*
import org.junit.Test

class QoreBugReportTest {
    private val base = QoreReportSnapshot(
        versionCode = 340, androidSdk = 35,
        device = null, sourceRate = null, outputRate = null, underruns = null,
        firstFrameMs = null, optionalWorkNormal = null,
        transitionMode = null, lyraEnabled = null, lyraProvider = null,
        lyraCacheCount = null, lyraCacheBytes = null,
        installedModules = null, enabledModules = null, savedCrash = null,
        exits = emptyList(), logs = emptyList(),
    )

    @Test fun rawPlaybackContentIsNotExportedEvenInUnknownEventMessages() {
        val report = QoreBugReport.render(base.copy(logs = listOf(
            PlaybackLogEntry("23:42:17.123", PlaybackLogLevel.ERROR,
                "https://example.test/secret?access_token=ATTACKTOKEN", "user@example.test"),
            PlaybackLogEntry("23:42:17.124", PlaybackLogLevel.INFO, "Ready to play in 92 ms", "private-song-id"),
            PlaybackLogEntry("23:42:17.125", PlaybackLogLevel.WARNING, "Ended early at voice transcript", "Cookie: session=private"),
            PlaybackLogEntry("23:42:17.126", PlaybackLogLevel.ERROR, "Notification didn't move to the mixed-in song", "/data/user/0/private"),
        )))
        for (secret in listOf("23:42", "https://", "ATTACKTOKEN", "user@example.test", "private-song-id",
            "voice transcript", "Cookie:", "/data/user/0", "92 ms")) {
            assertFalse("Exported raw content: $secret", report.contains(secret))
        }
        assertTrue(report.contains("ERROR: 2"))
        assertTrue(report.contains("Ready: 1"))
        assertTrue(report.contains("Early end: 1"))
        assertTrue(report.contains("CrossMix notification error: 1"))
        assertTrue(report.contains("Other: 1"))
    }

    @Test fun reportsOnlyCountsAndSafeExitNumbersFromCrash() {
        val raw = """
            Manufacturer: Hidden manufacturer
            Device: Hidden model
            Stacktrace:
            java.lang.IllegalStateException: private media /storage/emulated/0/private.mp3
                at com.mochyy.mochymusic.playback.dj.secretAccountFunction(Secret.kt:7)
                at com.mochyy.mochymusic.ui.someHiddenScreen(Screen.kt:21)
                at androidx.media3.someMethod(Secret.kt:90)
        """.trimIndent()
        val report = QoreBugReport.render(base.copy(savedCrash = raw, exits = listOf(QoreReportExit(true, 6, 0, 1, 2))))
        for (secret in listOf("Hidden manufacturer", "Hidden model", "private media", "/storage/", "private.mp3",
            "secretAccountFunction", "someHiddenScreen", "someMethod", "Secret.kt", "IllegalStateException")) {
            assertFalse(report.contains(secret))
        }
        assertTrue(report.contains("Saved Java exception: true"))
        assertTrue(report.contains("Stack frames: 3"))
        assertTrue(report.contains("Exception category: Illegal state"))
        assertTrue(report.contains("Lyra frames: 1"))
        assertTrue(report.contains("UI frames: 1"))
        assertTrue(report.contains("Media3 frames: 1"))
        assertTrue(report.contains("Analysis process | reason: 6 | status: 0 | PSS KiB: 1 | RSS KiB: 2"))
    }

    @Test fun legitimateZeroValuesAreDistinctFromUnavailableMetrics() {
        val report = QoreBugReport.render(base.copy(
            device = QoreDiagnosticSnapshot(1000, 0.0, null, 1_048_576, false, 0, false, null, -1.0, null),
            sourceRate = 96000, outputRate = 48000, underruns = 0,
            transitionMode = CrossmixMode.CROSSMIX, lyraEnabled = false, lyraProvider = QoreReportVoice.ANDROID,
            installedModules = 2, enabledModules = 0,
        ))
        for (expected in listOf("CPU (%): 0.00", "Available RAM (MiB): 1.00", "Battery (%): Unavailable",
            "Battery temperature (°C): -1.00", "Thermal status (Android 0–6): 0", "Underruns: 0",
            "Source sample rate (Hz): 96000", "Output sample rate (Hz): 48000",
            "CrossMix mode: CROSSMIX", "Enabled: false", "Voice engine: ANDROID", "Enabled: 0")) {
            assertTrue("Missing $expected", report.contains(expected))
        }
    }

    @Test fun providerAllowsOnlyBundledEngineIdentifiers() {
        assertEquals(QoreReportVoice.ANDROID, QoreBugReport.voiceProvider("android"))
        assertEquals(QoreReportVoice.FISH, QoreBugReport.voiceProvider("fish"))
        assertNull(QoreBugReport.voiceProvider("fish\napiKey=private"))
        assertNull(QoreBugReport.voiceProvider(""))
        assertNull(QoreBugReport.voiceProvider(null))
    }

    @Test fun lyraPhaseUsesFixedCategoryRatherThanErrorMessageOrBulletinSource() {
        val raw = "Error de locución: https://private.test/secret"
        val report = QoreBugReport.render(base.copy(lyraStatus = QoreBugReport.lyraStatus(raw)))
        assertTrue(report.contains("Last phase: FAILED"))
        assertFalse(report.contains("private.test"))
        assertEquals(QoreReportLyraStatus.COMPLETED, QoreBugReport.lyraStatus("Boletín anunciado · private station"))
        assertEquals(QoreReportLyraStatus.DEFERRED, QoreBugReport.lyraStatus("Hora pendiente · esperando ventana antes de la transición"))
        assertEquals(QoreReportLyraStatus.OTHER, QoreBugReport.lyraStatus("unrecognized secret"))
        assertNull(QoreBugReport.lyraStatus(null))
    }

    @Test fun eventHistoryAndProcessExitsAreBounded() {
        val logs = List(550) { PlaybackLogEntry("private", PlaybackLogLevel.DEBUG, "unclassified") }
        val exits = List(10) { QoreReportExit(false, it, 0, 2, 3) }
        val report = QoreBugReport.render(base.copy(logs = logs, exits = exits))
        assertTrue(report.contains("Recent events: 500"))
        assertTrue(report.contains("DEBUG: 500"))
        assertTrue(report.contains("Recent process exits: 6"))
        assertEquals(6, report.lineSequence().count { it.startsWith("Main process |") })
        assertFalse(report.contains("private"))
    }

    @Test fun nonFiniteMetricsAreReportedAsUnavailable() {
        val report = QoreBugReport.render(base.copy(
            device = QoreDiagnosticSnapshot(1000, Double.NaN, null, null, null, null, null, null, Double.POSITIVE_INFINITY, null),
        ))
        assertTrue(report.contains("CPU (%): Unavailable"))
        assertTrue(report.contains("Battery temperature (°C): Unavailable"))
        assertFalse(report.contains("Infinity"))
        assertFalse(report.contains("NaN"))
    }

    @Test fun extendedMetricsUseTypedValuesAndLabelHardwareWindow() {
        val report = QoreBugReport.render(base.copy(
            device = QoreDiagnosticSnapshot(10000, 75.0, null, null, null, 1, false, 50, 38.0, -600.0,
                initialBatteryCelsius = 37.8, hardwareAverageCurrentMa = -580.0, screenInteractive = true),
            nativeAnalysis = com.mochyy.mochymusic.crossmix.QoreNativeAnalysisSnapshot(3, 1, 1, 1, 1250),
            optionalAudioPrefetch = false,
        ))
        assertTrue(report.contains("Sample duration (ms): 10000"))
        assertTrue(report.contains("Battery current average (mA, hardware window): -580.00"))
        assertTrue(report.contains("Initial battery temperature (°C): 37.80"))
        assertTrue(report.contains("Native decodes active: 1"))
        assertTrue(report.contains("Optional audio prefetch budget: false"))
    }

    @Test fun displayReportDistinguishesRequestAndOsReportedFrequency() {
        val report = QoreBugReport.render(base.copy(display =
            com.mochyy.mochymusic.ui.theme.QoreDisplaySnapshot(
                com.mochyy.mochymusic.ui.theme.QoreDisplayMode.AUTO, 60f, 90f, true
            )
        ))
        assertTrue(report.contains("Window requested refresh (Hz): 60.00"))
        assertTrue(report.contains("Display refresh reported by Android (Hz): 90.00"))
        assertTrue(report.contains("ARR supported (Android 16+): true"))
    }

    @Test fun historicalAnalysisExitUsesOnlyClosedPhaseAndRelativeTiming() {
        val report = QoreBugReport.render(base.copy(
            exits = listOf(QoreReportExit(true, 5, 6, 1, 2, 3000L,
                LegacyAnalysisPhase.VOCAL_INFERENCE, true)),
        ))
        assertTrue(report.contains("Exit reason name: CRASH_NATIVE"))
        assertTrue(report.contains("Exit age (ms): 3000"))
        assertTrue(report.contains("Historical retired analysis process"))
        assertTrue(report.contains("Last recorded phase: VOCAL_INFERENCE"))
        assertFalse(report.contains("Worker CPU time"))
        assertNull(LegacyAnalysisPhase.decode("private account data".toByteArray()))
        assertEquals(500L, QoreBugReport.exitAge(2000L, 1500L))
        assertNull(QoreBugReport.exitAge(2000L, 2001L))
    }

    @Test fun nativeAnalysisCountersAndLyraReasonDoNotLeakRawText() {
        val report = QoreBugReport.render(base.copy(
            nativeAnalysis = com.mochyy.mochymusic.crossmix.QoreNativeAnalysisSnapshot(
                2, 1, 1, 0, 1234, memoryHits = 2, diskHits = 1, joined = 3,
                policySkips = 4, queueDrops = 5),
            lyraReason = QoreBugReport.lyraReason("Esperando transición"),
        ))
        assertTrue(report.contains("Native shared requests: 3"))
        assertTrue(report.contains("Native work budget skips: 4"))
        assertTrue(report.contains("Native queue-limit skips: 5"))
        assertTrue(report.contains("Lyra wait/operation reason: TRANSITION"))
        assertTrue(report.contains("Main process CPU (%): Unavailable"))
        assertEquals(QoreReportLyraReason.SONG_RETRIES_EXHAUSTED,
            QoreBugReport.lyraReason("Error de locución: reintentos agotados (canción)"))
        assertEquals(QoreReportLyraReason.NETWORK_OR_VOICE_FAILURE,
            QoreBugReport.lyraReason("Error de locución: https://private.test"))
        assertFalse(QoreBugReport.render(base.copy(lyraReason =
            QoreBugReport.lyraReason("Error de locución: https://private.test"))).contains("private.test"))
    }
    @Test fun visualReportContainsOnlyTypedProcessCounters() {
        val report = QoreBugReport.render(base.copy(visual =
            com.mochyy.mochymusic.ui.player.video.VisualPlaybackSnapshot(3L, 2L, 0L, 1L, 2L, 0L, 1L, canvasLoads = 6L, canvasRetries = 2L, canvasErrors = 1L, canvasFallbacks = 1L, canvasPolicySkips = 4L)
        ))
        assertTrue(report.contains("Independent video loads: 3"))
        assertTrue(report.contains("Audio-driven video seeks: 0"))
        assertTrue(report.contains("Manual video lookup failures: 1"))
        assertTrue(report.contains("Canvas loads: 6"))
        assertTrue(report.contains("Canvas recovery attempts: 2"))
        assertTrue(report.contains("Canvas player errors: 1"))
        assertTrue(report.contains("Canvas fallbacks: 1"))
        assertTrue(report.contains("Canvas policy skips: 4"))
        assertTrue(QoreBugReport.render(base).contains("Independent video loads: Unavailable"))
    }
}
