package com.mochyy.mochymusic.ui.screens.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.screens.devices.DeviceIntegrationRoute
import com.mochyy.mochymusic.ui.screens.settings.appmanager.AppManagerRoute
import com.mochyy.mochymusic.ui.screens.settings.devspace.DevPlaygroundRoute
import com.mochyy.mochymusic.ui.screens.settings.importsync.ImportSyncRoute
import com.mochyy.mochymusic.ui.screens.settings.importsync.YouTubeSyncRoute

// One presentation catalog for both layouts. Navigation and preferences remain owned by their
// existing screens. Module-defined catalogs and individual settings/search keys stay unchanged.
internal enum class SettingsHubAction { PAGE, FULL_PAGE, DEVICE_SHEET, QORE_PANEL, UPDATE_SHEET, ABOUT_SHEET }

internal data class SettingsHubItem(
    val id: String,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
    val route: String? = null,
    val action: SettingsHubAction = SettingsHubAction.PAGE,
)

internal data class SettingsHubGroup(
    val id: String,
    @StringRes val titleRes: Int,
    val items: List<SettingsHubItem>,
)

private fun SettingsCategoryDef.hubItem(action: SettingsHubAction = SettingsHubAction.PAGE) =
    SettingsHubItem(id, titleRes, iconRes, route, action)

private fun existing(id: String, action: SettingsHubAction = SettingsHubAction.PAGE) =
    SettingsCategoriesCatalog.first { it.id == id }.hubItem(action)

internal val SettingsHubGroups: List<SettingsHubGroup> = listOf(
    SettingsHubGroup("account", R.string.qore_settings_group_account, listOf(
        SettingsHubItem("profile", R.string.qore_settings_profile_recap, R.drawable.account, ListeningProfileRoute, SettingsHubAction.FULL_PAGE),
        SettingsHubItem("stats", R.string.hiqore_listening_stats, R.drawable.stats, "stats", SettingsHubAction.FULL_PAGE),
        SettingsHubItem("youtube_account", R.string.qore_settings_youtube_account, R.drawable.sync, YouTubeSyncRoute),
    )),
    SettingsHubGroup("audio", R.string.qore_settings_group_audio, listOf(existing("audio_lab"), existing("playback"))),
    SettingsHubGroup("lyra", R.string.qore_settings_group_lyra, listOf(
        SettingsHubItem("lyra", R.string.qore_settings_lyra, R.drawable.lyra_wave, MochyDjSettingsRoute),
    )),
    SettingsHubGroup("appearance", R.string.qore_settings_group_appearance, listOf(
        SettingsHubItem("qore", R.string.qore_settings_group_appearance, R.drawable.palette, action = SettingsHubAction.QORE_PANEL),
        existing("customisation"),
    )),
    SettingsHubGroup("player", R.string.qore_settings_group_player, listOf(existing("now_playing"))),
    SettingsHubGroup("library", R.string.qore_settings_group_library, listOf(
        SettingsHubItem("import_sync", R.string.experimental_import_sync_title, R.drawable.sync, ImportSyncRoute),
        existing("behaviour"),
    )),
    SettingsHubGroup("storage", R.string.qore_settings_group_storage, listOf(existing("storage"))),
    SettingsHubGroup("devices", R.string.qore_settings_group_devices, listOf(
        existing("devices", SettingsHubAction.DEVICE_SHEET),
        existing("integrations"),
    )),
    SettingsHubGroup("modules", R.string.qore_settings_group_modules, listOf(
        existing("modules"),
        existing("module_store", SettingsHubAction.FULL_PAGE),
    )),
    SettingsHubGroup("privacy", R.string.qore_settings_group_privacy, listOf(existing("security"))),
    SettingsHubGroup("advanced", R.string.qore_settings_group_advanced, listOf(
        SettingsHubItem("app_manager", R.string.app_manager, R.drawable.network_node, AppManagerRoute),
        SettingsHubItem("developer", R.string.hiqore_developer_settings, R.drawable.settings, "experimental_settings"),
        SettingsHubItem("diagnostics", R.string.playback_diagnostics_title, R.drawable.info, "playback_diagnostics", SettingsHubAction.FULL_PAGE),
        SettingsHubItem("playground", R.string.hiqore_developer_playground, R.drawable.settings, DevPlaygroundRoute),
        SettingsHubItem("updates", R.string.hiqore_updates_title, R.drawable.update, action = SettingsHubAction.UPDATE_SHEET),
        SettingsHubItem("about", R.string.hiqore_about_app, R.drawable.info, action = SettingsHubAction.ABOUT_SHEET),
    )),
)
