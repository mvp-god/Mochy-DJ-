package com.mochyy.mochymusic.ui.screens.settings.hiqore

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.screens.settings.ListeningProfileRoute
import com.mochyy.mochymusic.ui.screens.settings.MochyDjSettingsRoute
import com.mochyy.mochymusic.ui.screens.settings.NowPlayingSettingsRoute
import com.mochyy.mochymusic.ui.screens.settings.PlaybackSettingsRoute
import com.mochyy.mochymusic.ui.screens.settings.SecuritySettingsRoute
import com.mochyy.mochymusic.ui.screens.settings.integrations.IntegrationsRoute
import com.mochyy.mochymusic.ui.screens.settings.smartcanvas.SmartCanvasSettingsRoute

@Immutable
data class QoreSettingsCategory(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    @DrawableRes val iconRes: Int,
    val route: String,
    val opensAboutSheet: Boolean = false,
)

/**
 * Catálogo unificado de 11 categorías para HiQore Music 3.4.4.
 *
 * Corrección C06: cada categoría apunta a un destino real registrado en NavigationBuilder.kt
 * o a la hoja nativa showAboutSheet().
 */
object QoreSettingsCatalog {
    const val AboutActionRoute = "qore_about_sheet"

    val categories: List<QoreSettingsCategory> = listOf(
        QoreSettingsCategory(
            id = "account_profile",
            titleRes = R.string.qore_cat_account_title,
            subtitleRes = R.string.qore_cat_account_sub,
            iconRes = R.drawable.ic_qore_cat_account,
            route = IntegrationsRoute,
        ),
        QoreSettingsCategory(
            id = "audio_playback",
            titleRes = R.string.qore_cat_audio_title,
            subtitleRes = R.string.qore_cat_audio_sub,
            iconRes = R.drawable.ic_qore_cat_audio,
            route = PlaybackSettingsRoute,
        ),
        QoreSettingsCategory(
            id = "lyra_ai",
            titleRes = R.string.qore_cat_lyra_title,
            subtitleRes = R.string.qore_cat_lyra_sub,
            iconRes = R.drawable.ic_qore_lyra_waves,
            route = MochyDjSettingsRoute,
        ),
        QoreSettingsCategory(
            id = "appearance_motion",
            titleRes = R.string.qore_cat_appearance_title,
            subtitleRes = R.string.qore_cat_appearance_sub,
            iconRes = R.drawable.ic_qore_cat_appearance,
            route = "customisation_settings",
        ),
        QoreSettingsCategory(
            id = "video_smart_canvas",
            titleRes = R.string.qore_cat_smart_canvas_title,
            subtitleRes = R.string.qore_cat_smart_canvas_sub,
            iconRes = R.drawable.ic_qore_smart_canvas,
            route = SmartCanvasSettingsRoute,
        ),
        QoreSettingsCategory(
            id = "library_discovery",
            titleRes = R.string.qore_cat_library_title,
            subtitleRes = R.string.qore_cat_library_sub,
            iconRes = R.drawable.ic_qore_cat_library,
            route = "general_settings",
        ),
        QoreSettingsCategory(
            id = "stats_recap",
            titleRes = R.string.qore_cat_stats_title,
            subtitleRes = R.string.qore_cat_stats_sub,
            iconRes = R.drawable.ic_qore_cat_stats,
            route = ListeningProfileRoute,
        ),
        QoreSettingsCategory(
            id = "performance_storage",
            titleRes = R.string.qore_cat_performance_title,
            subtitleRes = R.string.qore_cat_performance_sub,
            iconRes = R.drawable.ic_qore_cat_performance,
            route = "storage_settings",
        ),
        QoreSettingsCategory(
            id = "modules_extensions",
            titleRes = R.string.qore_cat_modules_title,
            subtitleRes = R.string.qore_cat_modules_sub,
            iconRes = R.drawable.ic_qore_cat_modules,
            route = "modules",
        ),
        QoreSettingsCategory(
            id = "developer_center",
            titleRes = R.string.qore_cat_developer_title,
            subtitleRes = R.string.qore_cat_developer_sub,
            iconRes = R.drawable.ic_qore_cat_developer,
            route = SecuritySettingsRoute,
        ),
        QoreSettingsCategory(
            id = "about_hiqore",
            titleRes = R.string.qore_cat_about_title,
            subtitleRes = R.string.qore_cat_about_sub,
            iconRes = R.drawable.hiqore_isotipo,
            route = AboutActionRoute,
            opensAboutSheet = true,
        ),
    )

    val allRegisteredRoutes: Set<String> = categories
        .filterNot { it.opensAboutSheet }
        .mapTo(linkedSetOf()) { it.route } + setOf(NowPlayingSettingsRoute)
}
