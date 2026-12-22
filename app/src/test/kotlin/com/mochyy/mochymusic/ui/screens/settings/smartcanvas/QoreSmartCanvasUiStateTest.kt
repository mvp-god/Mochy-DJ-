package com.mochyy.mochymusic.ui.screens.settings.smartcanvas

import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasConfig
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasDurationMode
import com.mochyy.mochymusic.ui.player.video.QoreSmartCanvasQualityMode
import org.junit.Assert.assertEquals
import org.junit.Test

class QoreSmartCanvasUiStateTest {

    @Test
    fun uiStateFormatsRealCacheUsageAndReflectsPreferences() {
        val state = QoreSmartCanvasUiState(
            config = QoreSmartCanvasConfig(
                enabled = true,
                durationMode = QoreSmartCanvasDurationMode.LOOP_30,
                qualityMode = QoreSmartCanvasQualityMode.P480,
                syncWithTrack = false,
                autoOptimize = true,
                cacheLimitMiB = 200,
            ),
            cacheUsedBytes = 5L * 1024L * 1024L,
            effectiveQualityLines = 480,
            activeSourceCacheable = false,
        )
        assertEquals("5.0 MiB", state.formattedCacheUsed)
        assertEquals(QoreSmartCanvasDurationMode.LOOP_30, state.config.durationMode)
        assertEquals(QoreSmartCanvasQualityMode.P480, state.config.qualityMode)
    }
}
