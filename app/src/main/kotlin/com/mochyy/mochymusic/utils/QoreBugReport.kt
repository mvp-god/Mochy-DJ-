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
    val progress: LegacyAnalysisPhase? = null,
    val traceAvailable: Boolean? = null,
)

internal data class QorePreloadSnapshot(
    val attempts: Long,
    val promotions: Long,
    val lastReadyMs: Long?,
    val prefixHits: Long,
    val prefixReadBytes: Long,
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
    val lyraReason: QoreReportLyraReason? = null,
    val lyraEvents: List<String>? = null,
    val lyraEditorialProgress: Map<String, String>? = null,
    val nativeAnalysis: com.mochyy.mochymusic.crossmix.QoreNativeAnalysisSnapshot? = null,
    val optionalAudioPrefetch: Boolean? = null,
    val display: com.mochyy.mochymusic.ui.theme.QoreDisplaySnapshot? = null,
    val visual: com.mochyy.mochymusic.ui.player.video.VisualPlaybackSnapshot? = null,
    val thermalPressure: com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.Pressure? = null,
    val audibleVoices: List<QoreAudibleVoice>? = null,
    val lastAnnouncementLatencyMs: Long? = null,
    val lastAnnouncementPositionMs: Long? = null,
    val fishHttpStatus: Int? = null,
    val voiceFirstByteMs: Long? = null,
    val voiceCompleteMs: Long? = null,
    val voiceOnsetMs: Long? = null,
    val voicePlaybackMs: Long? = null,
    val preload: QorePreloadSnapshot? = null,
    val sourceBitrate: Int? = null,
    val dithered: Boolean? = null,
    val decodedEncoding: Int? = null,
    val outputEncoding: Int? = null,
    val djQore: com.mochyy.mochymusic.ui.component.DjQoreMonitorSnapshot? = null,
    val lyraDispatch: com.mochyy.mochymusic.playback.dj.LyraFishDispatchPolicy.LedgerSnapshot? = null,
)

internal enum class QoreReportVoice { ANDROID, FISH }
internal enum class QoreAudibleVoice { FISH_CLOUD, FISH_CACHE, ANDROID_EXPLICIT, UNKNOWN }
internal enum class QoreReportLyraStatus {
    DISABLED, WAITING, PREPARING, SPEAKING, COMPLETED, DEFERRED, CANCELLED, FAILED, OTHER
}

/** Old process exit markers can survive the upgrade. Decode only their old fixed labels. */
internal enum class LegacyAnalysisPhase {
    READ_REQUEST, LOAD_MODELS, BEAT_SESSION, BEAT_PREPARE, BEAT_INFERENCE, BEAT_CLOSE,
    VOCAL_SESSION, VOCAL_PREPARE, VOCAL_INFERENCE, VOCAL_CLOSE, WRITE_RESULT, TEARDOWN;
    companion object {
        fun decode(bytes: ByteArray?): LegacyAnalysisPhase? =
            if (bytes?.size == 4 && bytes[0] == 0x48.toByte() && bytes[1] == 0x51.toByte() && bytes[2] == 1.toByte())
                entries.getOrNull(bytes[3].toInt()) else null
    }
}

internal enum class QoreReportLyraReason {
    DISABLED, AUDIO_PROFILE, PAUSED_OR_IDLE, TRANSITION, BITPERFECT, MUTED, CAST,
    REQUEST_LISTENING, STRICT_INTRO, SPEECH_WINDOW, REENTRY_RETRY, SONG_RETRIES_EXHAUSTED,
    GREETING_RETRIES_EXHAUSTED, SONG_AND_GREETING_RETRIES_EXHAUSTED, NETWORK_OR_VOICE_FAILURE,
    PREPARING, SPEAKING, COMPLETED, CANCELLED, OTHER,
}

internal object QoreBugReport {
    fun lyraEvents(raw: String?): List<String>? = raw?.takeLast(2048)?.split(';')?.takeLast(16)?.filter {
        it in setOf("SONG_WINDOW_MISSED", "SONG_RETRY_EXHAUSTED", "HANDOFF_RELEASE",
            "CLOCK_SLOT_EXPIRED", "CLOCK_DEADLINE", "SONG_PREP_TIMEOUT", "CLOCK_PREP_TIMEOUT",
            "GREETING_PREP_TIMEOUT", "SONG_FAILED", "CLOCK_FAILED", "GREETING_FAILED",
            "OTHER_FAILED", "BLOCK_TRANSITION", "BLOCK_AUDIO_FOCUS", "BLOCK_STRICT_INTRO", "BLOCK_ROUTE", "BLOCK_INTRO_ENDED", "EDITORIAL_ASSET_FAILED", "EDITORIAL_RESERVATION_CHANGED", "SONG_STAGE_LATE", "CLOCK_STAGE_LATE", "SONG_AUDIBLE", "CLOCK_AUDIBLE", "GREETING_AUDIBLE", "OTHER_AUDIBLE")
    }
    // Report only a bounded list of fixed provider labels, never private text, URLs or timestamps.
    fun audibleVoices(raw: String?): List<QoreAudibleVoice>? = raw?.takeLast(4096)?.split(';')?.takeLast(32)?.mapNotNull { entry ->
        val match = Regex("[0-9]+:(fish-cloud|fish-cache|android-explicit|unknown)").matchEntire(entry) ?: return@mapNotNull null
        when (match.groupValues[1]) {
            "fish-cloud" -> QoreAudibleVoice.FISH_CLOUD
            "fish-cache" -> QoreAudibleVoice.FISH_CACHE
            "android-explicit" -> QoreAudibleVoice.ANDROID_EXPLICIT
            "unknown" -> QoreAudibleVoice.UNKNOWN
            else -> null
        }
    }

    fun lyraReason(raw: String?): QoreReportLyraReason? = when (raw) {
        null -> null
        "Locutor desactivado" -> QoreReportLyraReason.DISABLED
        "Locutor suspendido por el perfil de audio" -> QoreReportLyraReason.AUDIO_PROFILE
        "Esperando reproducción", "Esperando siguiente evento" -> QoreReportLyraReason.PAUSED_OR_IDLE
        "Esperando transición" -> QoreReportLyraReason.TRANSITION
        "Salida BitPerfect: mezcla de voz suspendida" -> QoreReportLyraReason.BITPERFECT
        "Salida silenciada" -> QoreReportLyraReason.MUTED
        "Salida remota (Cast)" -> QoreReportLyraReason.CAST
        "Escuchando tu solicitud" -> QoreReportLyraReason.REQUEST_LISTENING
        "Solo introducciones · esperando ventana instrumental" -> QoreReportLyraReason.STRICT_INTRO
        "FM · esperando ventana antes de la transición", "FM · locución aplazada por transición", "FM · anuncio fuera de la ventana de inicio" -> QoreReportLyraReason.SPEECH_WINDOW
        "FM · esperando intervalo o reintento", "FM · intervención pendiente" -> QoreReportLyraReason.REENTRY_RETRY
        "Error de locución: reintentos agotados (canción)" -> QoreReportLyraReason.SONG_RETRIES_EXHAUSTED
        "Error de locución: reintentos agotados (saludo)" -> QoreReportLyraReason.GREETING_RETRIES_EXHAUSTED
        "Error de locución: reintentos agotados (canción y saludo)" -> QoreReportLyraReason.SONG_AND_GREETING_RETRIES_EXHAUSTED
        else -> when (lyraStatus(raw)) {
            QoreReportLyraStatus.PREPARING -> QoreReportLyraReason.PREPARING
            QoreReportLyraStatus.SPEAKING -> QoreReportLyraReason.SPEAKING
            QoreReportLyraStatus.COMPLETED -> QoreReportLyraReason.COMPLETED
            QoreReportLyraStatus.CANCELLED -> QoreReportLyraReason.CANCELLED
            QoreReportLyraStatus.FAILED -> QoreReportLyraReason.NETWORK_OR_VOICE_FAILURE
            else -> QoreReportLyraReason.OTHER
        }
    }

    fun exitAge(now: Long, exit: Long): Long? = if (exit > 0L && now >= exit) now - exit else null
    // Stable Android ApplicationExitInfo public reason values; unknown newer codes remain numeric.
    fun exitReason(reason: Int): String = when (reason) {
        0 -> "UNKNOWN"
        1 -> "EXIT_SELF"
        2 -> "SIGNALED"
        3 -> "LOW_MEMORY"
        4 -> "CRASH"
        5 -> "CRASH_NATIVE"
        6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"
        8 -> "PERMISSION_CHANGE"
        9 -> "EXCESSIVE_RESOURCE_USAGE"
        10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"
        12 -> "DEPENDENCY_DIED"
        13 -> "OTHER"
        14 -> "FREEZER"
        15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"
        else -> "UNKNOWN"
    }

    fun voiceProvider(raw: String?): QoreReportVoice? = when (raw) {
        "android" -> QoreReportVoice.ANDROID
        "fish" -> QoreReportVoice.FISH
        else -> null
    }

    fun lyraStatus(raw: String?): QoreReportLyraStatus? = when {
        raw == null -> null
        raw == "Locutor desactivado" || raw == "Locutor suspendido por el perfil de audio" -> QoreReportLyraStatus.DISABLED
        raw == "Anunciando hora" || raw == "Reproduciendo locución" || raw == "Reproduciendo respuesta de Lyra" -> QoreReportLyraStatus.SPEAKING
        raw == "Canción anunciada" || raw == "Hora anunciada" || raw == "Intervención FM reproducida" || raw == "Respuesta de Lyra reproducida" ||
            raw.startsWith("Boletín anunciado · ") || raw.startsWith("Contexto musical anunciado · ") -> QoreReportLyraStatus.COMPLETED
        raw.startsWith("Preparando ") || raw in setOf("Generando locución…", "Generando respuesta de Lyra…") -> QoreReportLyraStatus.PREPARING
        raw.startsWith("Hora pendiente · ") || raw == "FM · locución aplazada por transición" || raw == "FM · anuncio fuera de la ventana de inicio" ||
            raw.startsWith("Preparación lenta · ") -> QoreReportLyraStatus.DEFERRED
        raw.startsWith("Esperando ") || raw == "FM · intervención pendiente" || raw.startsWith("FM · esperando ") ||
            raw in setOf("Salida BitPerfect: mezcla de voz suspendida", "Salida silenciada", "Salida remota (Cast)", "Escuchando tu solicitud") ||
            raw == "Solo introducciones · esperando ventana instrumental" -> QoreReportLyraStatus.WAITING
        raw.startsWith("Error del disparador: ") || raw.startsWith("Error de locución: ") || raw.startsWith("Error de respuesta: ") ||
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
        val pressure = snapshot.thermalPressure
        appendLine("Optional-work effective thermal level (0–6): ${value(pressure?.effectiveThermal)}")
        appendLine("Optional-work raw thermal level (0–6): ${value(pressure?.rawThermal)}")
        appendLine("Thermal headroom fraction (1 = severe threshold): ${decimal(pressure?.headroom?.toDouble())}")
        appendLine("Advisory battery temperature (°C): ${decimal(pressure?.batteryCelsius?.toDouble())}")
        appendLine("Advisory battery rise since previous recent sample (°C): ${decimal(pressure?.batteryRiseCelsius?.toDouble())}")
        appendLine("Early advisory heat protection: ${value(pressure?.advisoryLight)}")
        appendLine()
        appendLine("[Window frame timings | diagnostic UI sample, not video FPS]")
        val frames = device?.windowFrames
        appendLine("Measured UI frames (excluding first draw): ${value(frames?.measuredFrames)}")
        appendLine("Frames with Android deadline: ${value(frames?.framesWithDeadline)}")
        appendLine("Late UI frames: ${value(frames?.takeIf { it.framesWithDeadline > 0L }?.lateFrames)}")
        appendLine("Longest UI frame (ms): ${decimal(frames?.longestFrameMs)}")
        appendLine("Missed metrics callbacks (not dropped video frames): ${value(frames?.missedCallbacks)}")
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
        appendLine("Native memory cache hits: ${value(native?.memoryHits)}")
        appendLine("Native disk cache hits: ${value(native?.diskHits)}")
        appendLine("Native shared requests: ${value(native?.joined)}")
        appendLine("Native work budget skips: ${value(native?.policySkips)}")
        appendLine("Native queue-limit skips: ${value(native?.queueDrops)}")
        appendLine("Native interrupted-source cooldown skips: ${value(native?.retrySkips)}")
        appendLine()
        appendLine("[DJ QORE | playback measurements, no media metadata]")
        appendLine(snapshot.djQore?.privateReport() ?: "Unavailable")
        appendLine()
        appendLine("[Playback]")
        appendLine("Source sample rate (Hz): ${value(snapshot.sourceRate)}")
        appendLine("Output sample rate (Hz): ${value(snapshot.outputRate)}")
        appendLine("Source bit depth: ${value(snapshot.sourceBitDepth)}")
        appendLine("Decoded sample rate (Hz): ${value(snapshot.decodedRate)}")
        appendLine("Declared source bitrate (bps): ${value(snapshot.sourceBitrate)}")
        appendLine("PCM encoding IDs (decoded / configured): ${value(snapshot.decodedEncoding)} / ${value(snapshot.outputEncoding)}")
        appendLine("Dither: ${value(snapshot.dithered)}")
        appendLine("Output refers to AudioTrack configuration. Hardware delivery is unverified.")
        snapshot.preload?.let {
            appendLine("Performance segment attempts / promotions: ${it.attempts} / ${it.promotions}")
            appendLine("Last segment READY (ms): ${value(it.lastReadyMs)}")
            appendLine("Prefix cache hits / bytes read: ${it.prefixHits} / ${it.prefixReadBytes}")
        }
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
        appendLine("Last audible voice: ${snapshot.audibleVoices?.lastOrNull()?.name ?: "Unavailable"}")
        for (engine in QoreAudibleVoice.entries) {
            appendLine("Recent audible ${engine.name}: ${value(snapshot.audibleVoices?.count { it == engine })}")
        }
        appendLine("Last phase: ${snapshot.lyraStatus?.name ?: "Unavailable"}")
        appendLine("Lyra wait/operation reason: ${snapshot.lyraReason?.name ?: "Unavailable"}")
        appendLine("Recent Lyra events: ${snapshot.lyraEvents?.joinToString(", ") ?: "Unavailable"}")
        snapshot.lyraEditorialProgress?.toSortedMap()?.forEach { (category, progress) ->
            if (category in setOf("song","temporal","greeting","context","fact","weather") &&
                progress.matches(Regex("[0-9]{1,4}/[0-9]{1,4};pending=[0-9]{1,4};remaining=[0-9]{1,4}")))
                appendLine("Lyra editorial $category: $progress")
        }
        appendLine("Last song announcement decision to audible (ms): ${value(snapshot.lastAnnouncementLatencyMs?.takeIf { it >= 0L })}")
        appendLine("Last song announcement music position (ms): ${value(snapshot.lastAnnouncementPositionMs?.takeIf { it >= 0L })}")
        appendLine("Voice HTTP status: ${value(snapshot.fishHttpStatus?.takeIf { it in 100..599 })}")
        appendLine("Voice first response bytes (ms): ${value(snapshot.voiceFirstByteMs?.takeIf { it >= 0 })}")
        appendLine("Voice transfer complete (ms): ${value(snapshot.voiceCompleteMs?.takeIf { it >= 0 })}")
        appendLine("Voice onset (ms): ${value(snapshot.voiceOnsetMs?.takeIf { it >= 0 })}")
        appendLine("Voice audible playback (ms): ${value(snapshot.voicePlaybackMs?.takeIf { it >= 0 })}")
        appendLine("Cached clips: ${value(snapshot.lyraCacheCount)}")
        appendLine("Cache size (bytes): ${value(snapshot.lyraCacheBytes)}")
        snapshot.lyraDispatch?.let { d ->
            appendLine("Fish UTF-8 dispatched requests / bytes / last bytes: ${d.dispatchedRequests} / ${d.dispatchedUtf8Bytes} / ${d.lastDispatchedUtf8Bytes}")
            appendLine("Fish lifecycle ready / audible / discarded: ${d.readyCount} / ${d.audibleCount} / ${d.discardedCount}")
            appendLine("Fish cancelled before send / after send / duplicate blocked: ${d.cancelledBeforeSendCount} / ${d.cancelledAfterSendCount} / ${d.duplicateBlockedCount}")
        }
        appendLine()
        appendLine("[Visual playback | since player process start]")
        val visual = snapshot.visual
        appendLine("Independent video loads: ${value(visual?.independentLoads)}")
        appendLine("Synchronized video loads: ${value(visual?.synchronizedLoads)}")
        appendLine("Audio-driven video seeks: ${value(visual?.audioSeeks)}")
        appendLine("Video reload attempts: ${value(visual?.retries)}")
        appendLine("Visual position restores: ${value(visual?.restores)}")
        appendLine("Video player errors: ${value(visual?.errors)}")
        appendLine("Video decoder errors: ${value(visual?.decoderErrors)}")
        appendLine("Video network errors: ${value(visual?.networkErrors)}")
        appendLine("Other video errors: ${value(visual?.otherErrors)}")
        appendLine("Video quality reloads: ${value(visual?.qualityReloads)}")
        appendLine("Video watchdog recoveries: ${value(visual?.watchdogRecoveries)}")
        appendLine("Video expired sources: ${value(visual?.expiredSources)}")
        appendLine("Video source refresh attempts: ${value(visual?.refreshAttempts)}")
        appendLine("Video source refresh successes: ${value(visual?.refreshSuccesses)}")
        appendLine("Video recovery exhaustions: ${value(visual?.recoveryExhaustions)}")
        appendLine("Video same-source retries: ${value(visual?.sameSourceRetries)}")
        appendLine("Video verified rendered recovery: ${value(visual?.verifiedRecoveries)}")
        appendLine("Video last HTTP status: ${value(visual?.lastHttpStatus?.takeIf { it > 0L })}")
        for ((index, label) in listOf("0–25%", "25–50%", "50–75%", "75–100%").withIndex()) {
            appendLine("Video refresh at ${label}: ${value(visual?.refreshQuartiles?.getOrNull(index))}")
        }
        appendLine("Active video player sessions: ${value(visual?.activeVideoPlayers)}")
        appendLine("Dropped video frames: ${value(visual?.droppedVideoFrames)}")
        appendLine("Effective video lines: ${value(visual?.effectiveVideoLines?.takeIf { it > 0L })}")
        appendLine("Manual video lookup failures: ${value(visual?.manualFailures)}")
        appendLine("Canvas loads: ${value(visual?.canvasLoads)}")
        appendLine("Canvas recovery attempts: ${value(visual?.canvasRetries)}")
        appendLine("Canvas player errors: ${value(visual?.canvasErrors)}")
        appendLine("Canvas fallbacks: ${value(visual?.canvasFallbacks)}")
        appendLine("Canvas policy skips: ${value(visual?.canvasPolicySkips)}")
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
            appendLine("  Exit reason name: ${exitReason(it.reason)} | Exit age (ms): ${value(it.ageMs)} | Trace available: ${value(it.traceAvailable)}")
            if (it.analysisProcess) appendLine("  Historical retired analysis process | Last recorded phase: ${it.progress?.name ?: "Unavailable"}")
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
