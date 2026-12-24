// SettingsGridView.kt

package com.mochyy.mochymusic.ui.screens.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavBackStackEntry
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.containerTransformSource
import com.mochyy.mochymusic.ui.screens.settings.modules.ModuleSettingsGridPages
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.squarable
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.ui.theme.qoreMotionActive

internal val SettingsGridCardCornerRadius = 20.dp
private val SettingsGridCardShape by squarable { RoundedCornerShape(SettingsGridCardCornerRadius) }
private val SettingsGridCardColor = Color(0xFF171718)
private val SettingsGridCardSelectedColor = Color(0xFF2B2B2F)
private val SettingsSectionLabelColor = Color(0xFFAEAEB2)
private val SettingsCardHeight = 108.dp
private val SettingsGridGap = 10.dp

// canonical shared-element key for a settings grid card; strips optional query parameters like app_manager?focus={focus}
fun settingsCardTransformKey(route: String): String {
    val base = route.substringBefore('?')
    return "settings-card-$base"
}

/**
 * Tracks which Settings sub-page back-stack entries were opened by tapping a Grid card,
 * so the container-expand transition and predictive-back shrink only run for Grid mode
 * (never for List mode, recommendations, search results, or cross-page links).
 */
internal object SettingsGridTransition {
    private var pendingKey: String? = null
    private val openedEntries = HashMap<String, String>()

    fun arm(route: String) {
        pendingKey = settingsCardTransformKey(route)
    }

    fun clearPending() {
        pendingKey = null
    }

    fun claimForEntry(entry: NavBackStackEntry, route: String?): Boolean {
        if (route == null) return false
        val key = settingsCardTransformKey(route)
        if (openedEntries[entry.id] == key) return true
        if (pendingKey == key) {
            pendingKey = null
            openedEntries[entry.id] = key
            val observer = object : LifecycleEventObserver {
                override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                    if (event == Lifecycle.Event.ON_DESTROY) {
                        openedEntries.remove(entry.id)
                        source.lifecycle.removeObserver(this)
                    }
                }
            }
            entry.lifecycle.addObserver(observer)
            return true
        }
        return false
    }

    fun keyForEntry(entryId: String): String? = openedEntries[entryId]
}

@Composable
internal fun SettingsHubContent(
    gridMode: Boolean,
    selected: String?,
    enableExpandTransform: Boolean,
    open: (String) -> Unit,
    openFromGridCard: (String) -> Unit,
    openFullPage: (String) -> Unit,
    showUpdates: () -> Unit,
    showAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp),
    ) {
        SettingsHubGroups.forEach { group ->
            SettingsGridSectionTitle(
                text = stringResource(group.titleRes),
                topPadding = if (group == SettingsHubGroups.first()) 2.dp else 22.dp,
            )
            Column(verticalArrangement = Arrangement.spacedBy(SettingsGridGap)) {
                // The existing Appearance panel already has its own disclosure and real settings.
                if (group.items.any { it.action == SettingsHubAction.QORE_PANEL }) {
                    QoreAppearancePanel(Modifier.fillMaxWidth())
                }
                val items = group.items.filter { item ->
                    item.action != SettingsHubAction.QORE_PANEL &&
                        (item.id != "module_store" || com.mochyy.mochymusic.modules.browser.ModuleFeed.FeedUrl.isNotBlank())
                }
                val onItem: (SettingsHubItem) -> Unit = { item ->
                    when (item.action) {
                        SettingsHubAction.PAGE -> item.route?.let { if (gridMode) openFromGridCard(it) else open(it) }
                        SettingsHubAction.FULL_PAGE -> item.route?.let(openFullPage)
                        SettingsHubAction.DEVICE_SHEET -> item.route?.let(open)
                        SettingsHubAction.UPDATE_SHEET -> showUpdates()
                        SettingsHubAction.ABOUT_SHEET -> showAbout()
                        SettingsHubAction.QORE_PANEL -> Unit
                    }
                }
                if (gridMode) {
                    items.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(SettingsGridGap),
                        ) {
                            pair.forEach { item ->
                                SettingsGridCard(
                                    title = stringResource(item.titleRes),
                                    iconRes = item.iconRes,
                                    selected = item.route != null && selected == item.route,
                                    transformKey = if (enableExpandTransform && item.action == SettingsHubAction.PAGE)
                                        item.route?.let(::settingsCardTransformKey) else null,
                                    onClick = { onItem(item) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                } else {
                    items.forEach { item ->
                        CategoryBubble(
                            title = stringResource(item.titleRes),
                            iconRes = item.iconRes,
                            selected = item.route != null && selected == item.route,
                            onClick = { onItem(item) },
                        )
                    }
                }
                // Do not replace externally contributed settings pages with static placeholders.
                if (group.id == "modules") {
                    if (gridMode) {
                        ModuleSettingsGridPages(
                            open = openFromGridCard,
                            selected = selected,
                            enableExpandTransform = enableExpandTransform,
                        )
                    } else {
                        com.mochyy.mochymusic.ui.screens.settings.modules.ModuleSettingsPages(open = open, selected = selected)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGridSectionTitle(
    text: String,
    topPadding: androidx.compose.ui.unit.Dp = 22.dp,
) {
    Text(
        text = text,
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = SettingsSectionLabelColor,
        modifier = Modifier.padding(top = topPadding, bottom = 10.dp),
    )
}

@Composable
internal fun SettingsGridCard(
    title: String,
    @DrawableRes iconRes: Int,
    selected: Boolean,
    transformKey: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (selected) SettingsGridCardSelectedColor else SettingsGridCardColor
    val nativeGlass = qoreAreaGlassEnabled(QoreGlassArea.Cards)
    val borderColor = if (nativeGlass) MaterialTheme.colorScheme.primary.copy(alpha = .40f)
        else Color.White.copy(alpha = .14f)
    Box(
        modifier = modifier
            .height(SettingsCardHeight)
            .then(
                if (transformKey != null) {
                    Modifier.containerTransformSource(
                        key = transformKey,
                        cornerRadius = SettingsGridCardCornerRadius,
                    )
                } else {
                    Modifier
                },
            )
            .then(
                if (nativeGlass) Modifier.qoreGlassSurface(SettingsGridCardShape, bgColor)
                else Modifier.clip(SettingsGridCardShape).background(bgColor),
            )
            .then(
                if (selected) {
                    Modifier.border(1.dp, borderColor, SettingsGridCardShape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 16.dp, bottom = 15.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(19.dp),
            )
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = title,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp,
                lineHeight = 18.sp,
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun SettingsViewSwitcher(
    isGridView: Boolean,
    onSelectGrid: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillWidth = 116.dp
    val pillHeight = 42.dp
    val innerPad = 4.dp
    val segmentWidth = (pillWidth - innerPad * 2) / 2
    val pillShape = remember { RoundedCornerShape(21.dp) }
    val thumbShape = remember { RoundedCornerShape(17.dp) }

    // 0f = grid (left), 1f = list (right), read in graphicsLayer so sliding causes zero recompositions
    val slideFraction by animateFloatAsState(
        targetValue = if (isGridView) 0f else 1f,
        animationSpec = if (qoreMotionActive()) spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ) else snap(),
        label = "settingsViewPill",
    )

    val gridDesc = stringResource(R.string.settings_view_grid)
    val listDesc = stringResource(R.string.settings_view_list)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        SettingsGridSectionTitle(
            text = stringResource(R.string.settings_view_label),
            topPadding = 24.dp,
        )
        Box(
            modifier = Modifier
                .size(width = pillWidth, height = pillHeight)
                .then(
                    if (qoreAreaGlassEnabled(QoreGlassArea.Cards)) Modifier.qoreGlassSurface(pillShape, Color(0xFF232325), cornerRadiusDp = 21f)
                    else Modifier.clip(pillShape).background(Color(0xFF232325)),
                ),
        ) {
            // Sliding active pill indicator
            val thumbGlass = qoreAreaGlassEnabled(QoreGlassArea.Cards)
            Box(
                modifier = Modifier
                    .padding(innerPad)
                    .size(width = segmentWidth, height = pillHeight - innerPad * 2)
                    .graphicsLayer {
                        translationX = slideFraction * size.width
                    }
                    .then(
                        if (thumbGlass) Modifier.qoreNestedGlassWell(thumbShape, Color(0xFF3E3E42), QoreGlassArea.Cards, selected = true)
                        else Modifier.clip(thumbShape).background(Color(0xFF3E3E42))
                    ),
            )

            // Subtle vertical center divider matching the mockup
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(1.dp)
                    .height(16.dp)
                    .background(Color.White.copy(alpha = 0.22f)),
            )

            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            contentDescription = gridDesc
                            selected = isGridView
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelectGrid(true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GridView,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = if (isGridView) 0.95f else 0.55f),
                        modifier = Modifier.size(18.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            contentDescription = listDesc
                            selected = !isGridView
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelectGrid(false) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.FormatListBulleted,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = if (!isGridView) 0.95f else 0.55f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
