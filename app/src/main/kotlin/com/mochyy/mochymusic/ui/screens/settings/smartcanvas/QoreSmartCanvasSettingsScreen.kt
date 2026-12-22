package com.mochyy.mochymusic.ui.screens.settings.smartcanvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasCache
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasConfig
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasDurationMode
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasPolicy
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasPreferences
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasQualityMode
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.LocalQoreThermalState
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val SmartCanvasSettingsRoute = "smart_canvas_settings"

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun QoreSmartCanvasSettingsScreen(
    navController: NavController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appearance = LocalQoreAppearance.current
    val thermal = LocalQoreThermalState.current

    val (enabled, setEnabled) = rememberPreference(
        QoreSmartCanvasPreferences.EnabledKey,
        QoreSmartCanvasPreferences.DefaultEnabled,
    )
    val (durationRaw, setDurationRaw) = rememberPreference(
        QoreSmartCanvasPreferences.DurationModeKey,
        QoreSmartCanvasPreferences.DefaultDurationMode,
    )
    val (qualityRaw, setQualityRaw) = rememberPreference(
        QoreSmartCanvasPreferences.QualityModeKey,
        QoreSmartCanvasPreferences.DefaultQualityMode,
    )
    val (syncWithTrack, setSyncWithTrack) = rememberPreference(
        QoreSmartCanvasPreferences.SyncWithTrackKey,
        QoreSmartCanvasPreferences.DefaultSyncWithTrack,
    )
    val (autoOptimize, setAutoOptimize) = rememberPreference(
        QoreSmartCanvasPreferences.AutoOptimizeKey,
        QoreSmartCanvasPreferences.DefaultAutoOptimize,
    )
    val (cacheLimitMiB, setCacheLimitMiB) = rememberPreference(
        QoreSmartCanvasPreferences.CacheLimitMiBKey,
        QoreSmartCanvasPreferences.DefaultCacheLimitMiB,
    )

    var cacheUsedBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(cacheLimitMiB) {
        cacheUsedBytes = withContext(Dispatchers.IO) { QoreSmartCanvasCache.currentBytes(context) }
    }

    val config = QoreSmartCanvasConfig(
        enabled = enabled,
        durationMode = QoreSmartCanvasDurationMode.fromStored(durationRaw),
        qualityMode = QoreSmartCanvasQualityMode.fromStored(qualityRaw),
        syncWithTrack = syncWithTrack,
        autoOptimize = autoOptimize,
        cacheLimitMiB = QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(cacheLimitMiB),
    )

    val effectiveLines = QoreSmartCanvasPolicy.resolveMaxVideoLines(
        config = config,
        powerSaver = thermal.powerSaver,
        thermalStatus = thermal.thermalStatus,
        highVisualCapability = thermal.highVisualCapability,
    )

    val uiState = QoreSmartCanvasUiState(
        config = config,
        cacheUsedBytes = cacheUsedBytes,
        effectiveQualityLines = effectiveLines,
        activeSourceCacheable = false,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(QoreSignatureTokens.resolvedBackground(appearance, pureBlack = false))
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 20.dp),
    ) {
        Text(
            text = stringResource(R.string.qore_smart_canvas_title),
            color = QoreSignatureTokens.Pearl,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.qore_smart_canvas_subtitle),
            color = QoreSignatureTokens.Pearl.copy(alpha = 0.68f),
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(18.dp))
        QoreSmartCanvasControlPanel(
            state = uiState,
            onToggleEnabled = setEnabled,
            onSelectDuration = { setDurationRaw(it.storedValue) },
            onSelectQuality = { setQualityRaw(it.storedValue) },
            onToggleSync = setSyncWithTrack,
            onToggleAutoOptimize = setAutoOptimize,
            onSelectCacheLimit = { setCacheLimitMiB(QoreSmartCanvasPolicy.sanitizeCacheLimitMiB(it)) },
            onClearCache = {
                scope.launch(Dispatchers.IO) {
                    QoreSmartCanvasCache.clear(context)
                    val remaining = QoreSmartCanvasCache.currentBytes(context)
                    withContext(Dispatchers.Main) { cacheUsedBytes = remaining }
                }
            },
        )
        Spacer(Modifier.height(48.dp))
    }
}
