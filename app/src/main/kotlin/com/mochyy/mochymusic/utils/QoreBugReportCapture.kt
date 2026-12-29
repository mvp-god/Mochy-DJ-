package com.mochyy.mochymusic.utils

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.mochyy.mochymusic.BuildConfig
import com.mochyy.mochymusic.constants.effectiveTransitionModeOf
import com.mochyy.mochymusic.di.ModulesEntryPoint
import com.mochyy.mochymusic.playback.StreamDetails
import com.mochyy.mochymusic.playback.dj.DjVoice
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import com.mochyy.mochymusic.ui.launch.QoreLaunchTiming
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** No media metadata, network request, module configuration values or authentication data is read. */
internal suspend fun captureQoreBugReport(
    context: Context,
    device: QoreDiagnosticSnapshot,
    stream: StreamDetails?,
    preload: QorePreloadSnapshot? = null,
    djQore: com.mochyy.mochymusic.ui.component.DjQoreMonitorSnapshot? = null,
): String = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val prefs = DjVoice.prefs(app)
    val cache = DjVoice.cacheStats(app)
    val modules = EntryPointAccessors.fromApplication(app, ModulesEntryPoint::class.java)
        .moduleRegistry().entries.value
    val crash = runCatching {
        File(app.filesDir, CrashHandler.LAST_CRASH_FILE)
            .takeIf { it.isFile && it.length() <= 256 * 1024 }?.readText()
    }.getOrNull()
    val capturedAt = System.currentTimeMillis()
    val exits = if (Build.VERSION.SDK_INT >= 30) runCatching {
        app.getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(app.packageName, 0, 12)
            .orEmpty().filter { it.processName == app.packageName || it.processName == app.packageName + ":neural_analysis" }
            .take(6).map {
                val analysis = it.processName != app.packageName
                QoreReportExit(analysis, it.reason, it.status, it.pss, it.rss,
                    ageMs = QoreBugReport.exitAge(capturedAt, it.timestamp),
                    progress = if (analysis) LegacyAnalysisPhase.decode(it.processStateSummary) else null,
                    // Never export ANR traces or descriptions; record availability only.
                    traceAvailable = if (it.reason == 6) runCatching { it.traceInputStream?.use { true } ?: false }.getOrNull() else null)
            }
    }.getOrDefault(emptyList()) else emptyList()
    QoreBugReport.render(
        QoreReportSnapshot(
            versionCode = BuildConfig.VERSION_CODE,
            androidSdk = Build.VERSION.SDK_INT,
            device = device,
            sourceRate = stream?.sampleRate,
            preload = preload,
            djQore = djQore,
            sourceBitrate = stream?.bitrate,
            decodedEncoding = stream?.decodedEncoding,
            outputEncoding = stream?.outputEncoding,
            dithered = stream?.takeIf { it.decodedEncoding != null }?.dithered,
            outputRate = stream?.outputSampleRate,
            underruns = stream?.underruns,
            firstFrameMs = QoreLaunchTiming.firstFrameMs,
            optionalWorkNormal = PlaybackWorkBudget.current(app).extraPrefetch,
            transitionMode = effectiveTransitionModeOf(app.dataStore.data.first()),
            lyraEnabled = prefs.getBoolean("enabled", false),
            lyraProvider = QoreBugReport.voiceProvider(DjVoice.provider(app)),
            audibleVoices = QoreBugReport.audibleVoices(prefs.getString("fmAudibleProviders", null)),
            lastAnnouncementLatencyMs = prefs.getLong("fmAnnouncementLatencyMs", -1L).takeIf { it >= 0L },
            lastAnnouncementPositionMs = prefs.getLong("fmAnnouncementPositionMs", -1L).takeIf { it >= 0L },
            fishHttpStatus = prefs.getInt("fmVoiceHttpStatus", -1).takeIf { it in 100..599 },
            voiceFirstByteMs = prefs.getLong("fmVoiceFirstByteMs", -1L).takeIf { it >= 0 },
            voiceCompleteMs = prefs.getLong("fmVoiceCompleteMs", -1L).takeIf { it >= 0 },
            voiceOnsetMs = prefs.getLong("fmVoiceOnsetMs", -1L).takeIf { it >= 0 },
            voicePlaybackMs = prefs.getLong("fmVoicePlaybackMs", -1L).takeIf { it >= 0 },
            lyraCacheCount = cache.first,
            lyraCacheBytes = cache.second,
            installedModules = modules.size,
            enabledModules = modules.count { it.enabled },
            savedCrash = crash,
            exits = exits,
            logs = PlaybackLogManager.logs.value,
            sourceBitDepth = stream?.sourceBitDepth,
            decodedRate = stream?.decodedSampleRate,
            outputBufferBytes = stream?.outputBufferBytes,
            offload = stream?.offload,
            resampledFrom = stream?.resampledFrom,
            resampledTo = stream?.resampledTo,
            lyraStatus = QoreBugReport.lyraStatus(prefs.getString("automaticStatus", null)),
            lyraReason = QoreBugReport.lyraReason(prefs.getString("automaticStatus", null)),
            lyraEvents = QoreBugReport.lyraEvents(prefs.getString("fmRecentEventsV1", null)),
            lyraEditorialProgress = listOf("song","temporal","greeting","context","fact","weather")
                .mapNotNull { category -> prefs.getString("lyraProgress_$category",null)?.let { category to it } }
                .toMap(),
            nativeAnalysis = com.mochyy.mochymusic.crossmix.QoreNativeAnalysisDiagnostics.snapshot(),
            optionalAudioPrefetch = PlaybackWorkBudget.current(app).audioPrefetch,
            display = com.mochyy.mochymusic.ui.theme.QoreDisplayRuntime.snapshot(context),
            visual = com.mochyy.mochymusic.ui.player.video.VisualPlaybackDiagnostics.snapshot(),
            thermalPressure = PlaybackWorkBudget.pressure(app),
            lyraDispatch = com.mochyy.mochymusic.playback.dj.LyraFishDispatchPolicy.ledger.snapshot(),
        )
    )
}
