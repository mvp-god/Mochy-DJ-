package com.mochyy.mochymusic.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHubCatalogTest {
    private val items = SettingsHubGroups.flatMap { it.items }

    @Test
    fun everyFunctionalGroupIsPresentExactlyOnce() {
        assertEquals(
            listOf("account", "audio", "lyra", "appearance", "player", "library", "storage", "devices", "modules", "privacy", "advanced"),
            SettingsHubGroups.map { it.id },
        )
        assertTrue(SettingsHubGroups.all { it.items.isNotEmpty() })
        assertEquals(items.size, items.map { it.id }.distinct().size)
    }

    @Test
    fun everyLegacyCategoryRemainsWithSameRouteAndResource() {
        SettingsCategoriesCatalog.forEach { old ->
            val item = items.single { it.id == old.id }
            assertEquals(old.route, item.route)
            assertEquals(old.titleRes, item.titleRes)
            assertEquals(old.iconRes, item.iconRes)
        }
        assertEquals("audio_lab", findSettingsCategory("audio")?.id)
        assertEquals("customisation", findSettingsCategory("appearance")?.id)
        assertEquals("now_playing", findSettingsCategory("lyrics")?.id)
        assertEquals("module_store", findSettingsCategory("store")?.id)
    }

    @Test
    fun baselineRoutesAndRealAccountImportDiagnosticsRemainReachable() {
        val expected = setOf(
            "audio_lab", "playback_settings", "mochy_dj_settings", "now_playing_settings",
            "general_settings", "customisation_settings", "storage_settings", "security_settings",
            "integrations_settings", "device_integration", "modules", "module_browser", "listening_profile",
            "app_manager", "experimental_settings", DevPlaygroundRouteForTest,
            "stats", "youtube_sync", "import_sync", "playback_diagnostics",
        )
        val routes = items.mapNotNull { it.route }
        assertEquals(expected, routes.toSet())
        assertEquals(routes.size, routes.distinct().size)
    }

    @Test
    fun sheetsAndInlinePanelCannotBeMistakenForRoutes() {
        val nonPage = items.filter { it.route == null }.associate { it.id to it.action }
        assertEquals(mapOf(
            "qore" to SettingsHubAction.QORE_PANEL,
            "updates" to SettingsHubAction.UPDATE_SHEET,
            "about" to SettingsHubAction.ABOUT_SHEET,
        ), nonPage)
        assertEquals(SettingsHubAction.DEVICE_SHEET, items.single { it.id == "devices" }.action)
        assertEquals(setOf("profile", "stats", "module_store", "diagnostics"),
            items.filter { it.action == SettingsHubAction.FULL_PAGE }.map { it.id }.toSet())
    }

    @Test
    fun directSearchRoutesAndLegacyHighlightsCoexist() {
        listOf("stats", "import_sync", "module_browser", "playback_diagnostics").forEach { route ->
            assertTrue(SettingsIndex.any { it.route == route })
        }
        assertNotNull(SettingsIndex.firstOrNull { it.highlightKey == "Import & sync" && it.route == "experimental_settings" })
        assertNotNull(SettingsIndex.firstOrNull { it.highlightKey == "Playback diagnostics" && it.route == "experimental_settings" })
        assertNotNull(SettingsIndex.firstOrNull { it.highlightKey == "Locutor FM y Radio" && it.route == MochyDjSettingsRoute })
    }

    private companion object {
        const val DevPlaygroundRouteForTest = "developer_playground"
    }
}
