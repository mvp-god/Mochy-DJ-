package com.mochyy.mochymusic.ui.screens.settings.hiqore

import com.mochyy.mochymusic.ui.player.menu.QorePlayerMenuPolicy
import com.mochyy.mochymusic.ui.screens.profile.QoreProfileSummaryMapper
import com.mochyy.mochymusic.ui.screens.settings.smartcanvas.SmartCanvasSettingsRoute
import com.mochyy.mochymusic.viewmodels.ListenTotal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QoreUnifiedSettingsAndMenuTest {

    @Test
    fun unifiedSettingsContainsExactlyElevenCategoriesWithRealDestinations() {
        assertEquals(11, QoreSettingsCatalog.categories.size)
        val ids = QoreSettingsCatalog.categories.map { it.id }.toSet()
        assertEquals(11, ids.size)
        assertTrue(QoreSettingsCatalog.categories.all { it.route.isNotBlank() })
        assertTrue(QoreSettingsCatalog.allRegisteredRoutes.contains(SmartCanvasSettingsRoute))
    }

    @Test
    fun qorePlayerMenuIsActiveByDefaultAndCoversRequiredActions() {
        assertTrue(QorePlayerMenuPolicy.activeByDefault())
        assertTrue(QorePlayerMenuPolicy.requiredActionIds.containsAll(
            listOf("backdrop_mode", "wrong_video", "video_quality", "smart_canvas", "output_devices", "volume_speed")
        ))
    }

    @Test
    fun profileSummaryMapsRealUserProfileViewModelDataWithoutSimulatedValues() {
        val empty = QoreProfileSummaryMapper.fromRealData(emptyList(), likedCount = 0, playlistsCount = 0, topArtistsCount = 0)
        assertFalse(empty.hasHistory)
        assertEquals(0L, empty.totalMinutesPlayed)

        val real = QoreProfileSummaryMapper.fromRealData(
            listens = listOf(ListenTotal("ALL TIME", songs = 42, playTimeMs = 150 * 60_000L)),
            likedCount = 18,
            playlistsCount = 5,
            topArtistsCount = 9,
        )
        assertTrue(real.hasHistory)
        assertEquals(42, real.totalSongsPlayed)
        assertEquals(150L, real.totalMinutesPlayed)
        assertEquals(18, real.likedSongsCount)
        assertEquals(5, real.playlistsCount)
    }
}
