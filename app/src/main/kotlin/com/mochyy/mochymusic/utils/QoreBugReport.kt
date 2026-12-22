package com.mochyy.mochymusic.utils

import java.util.Locale

/**
 * Explicit export schema. Free-form diagnostics may contain media IDs, URLs, account credentials,
 * filesystem paths or voice text. None of that is copied to the report, including from modules.
 * Prefer typed fields and fixed event labels to trying to recognize every possible secret.
 */
internal data class QoreReportExit(
    val analysisProcess: Boolean,
    val reason: Int,
    val status: Int,
    val pssKiB: Long,
    val rssKiB: Long,
    val ageMs: Long? = null,
    val progress: com.mochyy.mochymusic.crossmix.NeuralProgress? = null,
    val matchesLastNeuralJob: Boolean? = null,
)

internal data class QoreReportSnapshot(
    val versionCode: Int,
    val androidSdk: Int,
    val device: QoreDiagnosticSnapshot?,
    val sourceRate: Int?,
    val outputRate: Int?,
    val underruns: Int?,
    val firstFrameMs: Long?,
    val optionalWorkNormal: Boolean?,
    val transitionMode: com.mochyy.mochymusic.constants.CrossmixMode?,
    val lyraEnabled: Boolean?,
    val lyraProvider: QoreReportVoice?,
    val lyraCacheCount: Int?,
    val lyraCacheBytes: Long?,
    val installedModules: Int?,
    val enabledModules: Int?,
    val savedCrash: String?,
    val exits: List<QoreReportExit>,
    val logs: List<PlaybackLogEntry>,
    // Audio measurements only; no codec, track or device names.
    val sourceBitDepth: Int? = null,
    val decodedRate: Int? = null,
    val outputBufferBytes: Int? = null,
    val offload: Boolean? = null,
    val resampledFrom: Int? = null,
    val resampledTo: Int? = null,
    val lyraStatus: QoreReportLyraStatus? = null,
    val neural: com.mochyy.mochymusic.crossmix.NeuralDiagnosticSnapshot? = null,
    val nativeAnalysis: com.mochyy.mochymusic.crossmix.QoreNativeAnalysisSnapshot? = null,
    val optionalAudioPrefetch: Boolean? = null,
    val display: com.mochyy.mochymusic.ui.theme.QoreDisplaySnapshot? = null,
    val visual: com.mochyy.mochymusic.ui.player.video.VisualPlaybackSnapshot? = null,
)

internal enum class QoreReportVoice { ANDROID, FISH }
internal enum class QoreReportLyraStatus {
    DISABLED, WAITING, PREPARING, SPEAKING, COMPLETED, DEFERRED, CANCELLED, FAILED, OTHER
}

internal object QoreBugReport {
    fun voiceProvider(raw: String?): QoreReportVoice? = when (raw) {
        "android" -> QoreReportVoice.ANDROID
        "fish" -> QoreReportVoice.FISH
        else -> null
    }

    fun lyraStatus(raw: String?): QoreReportLyraStatus? = when {
        raw == null -> null
        raw == "Locutor desactivado" || raw == "Locutor suspendido por el perfil de audio" -> QoreReportLyraStatus.DISABLED
        raw == "Anunciando hora" || raw == "Reproduciendo locución" -> QoreReportLyraStatus.SPEAKING
        raw == "Canción anunciada" || raw == "Hora anunciada" || raw == "Intervención FM reproducida" ||
            raw.startsWith("Boletín anunciado · ") || raw.startsWith("Contexto musical anunciado · ") -> QoreReportLyraStatus.COMPLETED
        raw.startsWith("Preparando ") || raw == "Generando locución…" -> QoreReportLyraStatus.PREPARING
        raw.startsWith("Hora pendiente · ") || raw == "FM · locución aplazada por transición" ||
            raw.startsWith("Preparación lenta · ") -> QoreReportLyraStatus.DEFERRED
        raw.startsWith("Esperando ") || raw == "FM · intervención pendiente" || raw.startsWith("FM · esperando ") ||
            raw == "Solo introducciones · esperando ventana instrumental" -> QoreReportLyraStatus.WAITING
        raw.startsWith("Error del disparador: ") || raw.startsWith("Error de locución: ") ||
            raw == "Tiempo de espera de locución agotado" -> QoreReportLyraStatus.FAILED
        raw == "Salida de audio cambiada · locución cancelada" || raw == "Introducción omitida" ||
            raw == "Ventana instrumental terminada" -> QoreReportLyraStatus.CANCELLED
        else -> QoreReportLyraStatus.OTHER
    }

    fun render(snapshot: QoreReportSnapshot): String = buildString {
        appendLine("HiQore Music | Qore Bug Reporter | schema 1")
        appendLine("Generated on demand. No automatic transmission.")
        appendLine("App version code: ${snapshot.versionCode}")
        appendLine("Android SDK: ${snapshot.androidSdk}")
        appendLine()
        appendLine("[Device metrics]")
        val device = snapshot.device
        appendLine("Sample duration (ms): ${value(device?.sampleMs)}")
        appendLine("Main process CPU (%): ${decimal(device?.mainProcessCpuPercent)}")
        appendLine("Main process PSS (KiB): ${value(device?.mainProcessPssKiB)}")
        appendLine("Available RAM (MiB): ${decimal(device?.availableRamBytes?.div(1_048_576.0))}")
        appendLine("Low memory: ${value(device?.lowMemory)}")
        appendLine("Thermal status (Android 0–6): ${value(device?.thermalStatus)}")
        appendLine("Battery saver: ${value(device?.powerSaver)}")
        appendLine("Battery (%): ${value(device?.batteryPercent)}")
        appendLine("Battery temperature (°C): ${decimal(device?.batteryCelsius)}")
        appendLine("Battery current (mA): ${decimal(device?.batteryCurrentMa)}")
        appendLine("Initial battery temperature (°C): ${decimal(device?.initialBatteryCelsius)}")
        appendLine("Battery current average (mA, hardware window): ${decimal(device?.hardwareAverageCurrentMa)}")
        appendLine("Screen interactive at capture end: ${value(device?.screenInteractive)}")
        appendLine("Optional audio prefetch budget: ${value(snapshot.optionalAudioPrefetch)}")
        appendLine()
        appendLine("[Adaptive display]")
        appendLine("Selected display mode: ${snapshot.display?.mode?.name ?: "Unavailable"}")
        appendLine("Window requested refresh (Hz): ${decimal(snapshot.display?.requestedHz?.toDouble())}")
        appendLine("Display refresh reported by Android (Hz): ${decimal(snapshot.display?.effectiveHz?.toDouble())}")
        appendLine("ARR supported (Android 16+): ${value(snapshot.display?.arr)}")
        appendLine()
        appendLine("[Native CrossMix analysis | since player process start]")
        val native = snapshot.nativeAnalysis
        appendLine("Native decodes started: ${value(native?.started)}")
        appendLine("Native decodes active: ${value(native?.active)}")
        appendLine("Native decodes completed: ${value(native?.completed)}")
        appendLine("Native decodes interrupted: ${value(native?.interrupted)}")
        appendLine("Native decode cumulative wall (ms): ${value(native?.wallMs)}")
        appendLine()
        appendLine("[Playback]")
        appendLine("Source sample rate (Hz): ${value(snapshot.sourceRate)}")
        appendLine("Output sample rate (Hz): ${value(snapshot.outputRate)}")
        appendLine("Source bit depth: ${value(snapshot.sourceBitDepth)}")
        appendLine("Decoded sample rate (Hz): ${value(snapshot.decodedRate)}")
        appendLine("Output buffer (bytes): ${value(snapshot.outputBufferBytes)}")
        appendLine("Audio offload: ${value(snapshot.offload)}")
        appendLine("Resampled from (Hz): ${value(snapshot.resampledFrom)}")
        appendLine("Resampled to (Hz): ${value(snapshot.resampledTo)}")
        appendLine("Underruns: ${value(snapshot.underruns)}")
        appendLine("First frame (ms): ${value(snapshot.firstFrameMs)}")
        appendLine("Normal optional work budget: ${value(snapshot.optionalWorkNormal)}")
        appendLine("CrossMix mode: ${snapshot.transitionMode?.name ?: "Unavailable"}")
        appendLine()
        appendLine("[Lyra]")
        appendLine("Enabled: ${value(snapshot.lyraEnabled)}")
        appendLine("Voice engine: ${snapshot.lyraProvider?.name ?: "Unavailable"}")
        appendLine("Last phase: ${snapshot.lyraStatus?.name ?: "Unavailable"}")
        appendLine("Cached clips: ${value(snapshot.lyraCacheCount)}")
        appendLine("Cache size (bytes): ${value(snapshot.lyraCacheBytes)}")
        appendLine()
        appendLine("[Visual playback | since player process start]")
        val visual = snapshot.visual
        appendLine("Independent video loads: ${value(visual?.independentLoads)}")
        appendLine("Synchronized video loads: ${value(visual?.synchronizedLoads)}")
        appendLine("Audio-driven video seeks: ${value(visual?.audioSeeks)}")
        appendLine("Video reload attempts: ${value(visual?.retries)}")
        appendLine("Visual position restores: ${value(visual?.restores)}")
        appendLine("Video player errors: ${value(visual?.errors)}")
        appendLine("Manual video lookup failures: ${value(visual?.manualFailures)}")
        appendLine("Smart Canvas mode: ${visual?.smartCanvasMode ?: "Unavailable"}")
        appendLine("Smart Canvas requested duration (ms): ${value(visual?.requestedDurationMs)}")
        appendLine("Smart Canvas effective duration (ms): ${value(visual?.effectiveDurationMs)}")
        appendLine("Effective visual quality (lines): ${value(visual?.effectiveQualityLines)}")
        appendLine("Active visual sessions: ${value(visual?.activeVisualSessions)}")
        appendLine("Visual surface attached: ${value(visual?.surfaceAttached)}")
        appendLine("Visual cache size (bytes): ${value(visual?.visualCacheBytes)}")
        appendLine("Visual cache hits / misses: ${value(visual?.cacheHits)} / ${value(visual?.cacheMisses)}")
        appendLine("Last visual error code: ${value(visual?.lastErrorCode)}")
        appendLine("Visual fallback reason: ${visual?.fallbackReason ?: "Unavailable"}")
        appendLine("Visual animation tier: ${visual?.animationTier ?: "Unavailable"}")
        appendLine("Visual thermal / power saver: ${value(visual?.thermalStatus)} / ${value(visual?.powerSaver)}")
        appendLine()
        appendLine("[Neural analysis | since player process start]")
        val neural = snapshot.neural
        val last = neural?.lastSample
        appendLine("Submitted jobs: ${value(neural?.submitted)}")
        appendLine("Ready jobs: ${value(neural?.ready)}")
        appendLine("Skipped jobs: ${value(neural?.skipped)}")
        appendLine("Failed jobs: ${value(neural?.failed)}")
        appendLine("Cancelled jobs: ${value(neural?.cancelled)}")
        appendLine("Disk evidence hits: ${value(neural?.diskEvidenceHits)}")
        appendLine("Cached evidence capture avoided: ${value(neural?.cacheCaptureAvoided)}")
        appendLine("Last job status: ${neural?.lastStatus?.name ?: "Unavailable"}")
        appendLine("Last job cause: ${neural?.lastCause?.name ?: "Unavailable"}")
        appendLine("Last worker phase: ${neural?.lastProgress?.name ?: "Unavailable"}")
        appendLine("Last requested threads: ${value(neural?.lastBudget?.threads)}")
        appendLine("Last requested window (seconds): ${value(neural?.lastBudget?.windowSeconds)}")
        appendLine("Last requested tail: ${value(neural?.lastBudget?.tail)}")
        appendLine("Last requested window count: ${value(neural?.lastWindows)}")
        appendLine("Worker wall time (ms): ${value(last?.wallMs)}")
        appendLine("Worker CPU time (ms): ${value(last?.cpuMs)}")
        appendLine("Worker PSS before (KiB): ${value(last?.pssBeforeKiB)}")
        appendLine("Worker PSS after (KiB): ${value(last?.pssAfterKiB)}")
        com.mochyy.mochymusic.crossmix.NeuralStage.entries.forEach { stage ->
            appendLine("${stage.name} wall time (ms): ${value(last?.stages?.get(stage))}")
        }
        appendLine("PSS readings are samples, not a peak; no worker reply means unavailable.")
        appendLine()
        appendLine("[Modules]")
        appendLine("Installed: ${value(snapshot.installedModules)}")
        appendLine("Enabled: ${value(snapshot.enabledModules)}")
        appendLine()
        append(crashSummary(snapshot.savedCrash, snapshot.exits))
        appendLine()
        append(logSummary(snapshot.logs))
    }

    fun crashSummary(raw: String?, exits: List<QoreReportExit>): String = buildString {
        appendLine("[Crash summary]")
        appendLine("Saved Java exception: ${raw != null}")
        // Only constant categories, not exception text or stack frame strings.
        val crash = raw?.substringAfter("Stacktrace:", missingDelimiterValue = "")?.take(262_144)
        val stack = crash?.lineSequence()?.filter { it.trimStart().startsWith("at ") }?.toList().orEmpty()
        appendLine("Stack frames: ${if (raw != null) stack.count().toString() else "Unavailable"}")
        if (raw != null) {
            val exception = crash?.lineSequence()?.firstOrNull { line ->
                val value = line.trim()
                value.isNotEmpty() && !value.startsWith("=")
            }?.trim()?.substringBefore(':')
            appendLine("Exception category: ${when (exception) {
                "java.lang.OutOfMemoryError" -> "Out of memory"
                "java.lang.IllegalStateException" -> "Illegal state"
                "java.lang.SecurityException" -> "Security"
                "java.lang.NullPointerException" -> "Null value"
                "java.lang.IllegalArgumentException" -> "Illegal argument"
                "java.io.IOException", "java.io.FileNotFoundException" -> "I/O"
                else -> "Other"
            }}")
            val categories = mapOf(
                "Playback" to "at com.mochyy.mochymusic.playback.",
                "Lyra" to "at com.mochyy.mochymusic.playback.dj.",
                "CrossMix" to "at com.mochyy.mochymusic.crossmix.",
                "Modules" to "at com.mochyy.mochymusic.modules.",
                "UI" to "at com.mochyy.mochymusic.ui.",
                "Media3" to "at androidx.media3.",
            )
            categories.forEach { (label, prefix) ->
                appendLine("$label frames: ${stack.count { it.trimStart().startsWith(prefix) }}")
            }
        }
        appendLine("Recent process exits: ${exits.size.coerceAtMost(6)}")
        exits.take(6).forEach {
            appendLine("${if (it.analysisProcess) "Analysis" else "Main"} process | reason: ${it.reason} | status: ${it.status} | PSS KiB: ${it.pssKiB} | RSS KiB: ${it.rssKiB}")
            if (it.analysisProcess) appendLine("  Exit age (ms): ${value(it.ageMs)} | Last recorded phase: ${it.progress?.name ?: "Unavailable"} | Matches last worker PID/time: ${value(it.matchesLastNeuralJob)}")
        }
    }

    fun logSummary(logs: List<PlaybackLogEntry>): String = buildString {
        appendLine("[Playback event summary]")
        val bounded = logs.takeLast(500)
        appendLine("Recent events: ${bounded.size}")
        PlaybackLogLevel.entries.forEach { level ->
            appendLine("${level.name}: ${bounded.count { it.level == level }}")
        }
        val categories = bounded.groupingBy { eventCategory(it.message) }.eachCount()
        listOf("Ready", "Early end", "Stream validated", "Crossfade notification error", "CrossMix notification error", "Other")
            .forEach { appendLine("$it: ${categories[it] ?: 0}") }
    }

    private fun eventCategory(message: String): String = when {
        message.matches(Regex("""Ready to play in \d+ ms""")) -> "Ready"
        message.startsWith("Ended early at ") -> "Early end"
        message == "Stream validated" -> "Stream validated"
        message == "Notification didn't move to the crossfaded song" -> "Crossfade notification error"
        message == "Notification didn't move to the mixed-in song" -> "CrossMix notification error"
        else -> "Other"
    }

    private fun value(value: Number?): String = value?.toString() ?: "Unavailable"
    private fun value(value: Boolean?): String = value?.toString() ?: "Unavailable"
    private fun decimal(value: Double?): String =
        value?.takeIf { it.isFinite() }?.let { "%.2f".format(Locale.ROOT, it) } ?: "Unavailable"
}
