// HiQore Module Center: the existing on-device module registry, grouped without a remote store.
package com.mochyy.mochymusic.ui.screens.settings.modules

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.modules.ModuleCategories
import com.mochyy.mochymusic.modules.ModuleCategory
import com.mochyy.mochymusic.ui.component.LocalZoomOutOverlayState
import com.mochyy.mochymusic.ui.screens.settings.appmanager.appManagerRoute
import com.mochyy.mochymusic.ui.screens.settings.devspace.openDevUrl
import com.mochyy.mochymusic.ui.theme.CircleShape
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.ui.theme.QoreAmbientBackdrop
import com.mochyy.mochymusic.ui.theme.LocalQoreAmbientHost
import com.mochyy.mochymusic.ui.theme.qoreAmbientPageColor
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.utils.stableStatusBars
import com.mochyy.mochymusic.ui.utils.stableSystemBars
import com.mochyy.mochymusic.viewmodels.ModulesViewModel

const val ModulesRoute = "modules"
const val ModuleRoutePattern = "module/{id}"
fun moduleRoute(id: String) = "module/${android.net.Uri.encode(id)}"

/** Existing upstream specification; not a module store and not a new installation mechanism. */
const val ModuleDocsUrl = "https://realidkroo.github.io/Mochy-Music/wiki/#modules-types"

internal val ModuleGlassBase = Color(0xFF17241E)
internal val ModuleGlassAccent = Color(0xFFBBE67E)
internal val ModuleGlassText = Color(0xFFD0D9D4)

private val HubShelves = listOf(
    ModuleCategory.Looks, ModuleCategory.Sources, ModuleCategory.Packs,
    ModuleCategory.Integrations, ModuleCategory.AudioFx, ModuleCategory.Minigames,
)

/** Preserve wire names and category mapping: only the headings change. */
internal val ModuleCategory.qoreTitle: Int
    get() = when (this) {
        ModuleCategory.Looks -> R.string.hiqore_modules32_looks
        ModuleCategory.Sources -> R.string.hiqore_modules32_sources
        ModuleCategory.Packs -> R.string.hiqore_modules32_packs
        ModuleCategory.Integrations -> R.string.hiqore_modules32_integrations
        ModuleCategory.AudioFx -> R.string.hiqore_modules32_audio_fx
        ModuleCategory.Minigames -> R.string.hiqore_modules32_minigames
        else -> label
    }

private val ModuleCategory.qoreDescription: Int
    get() = when (this) {
        ModuleCategory.Looks -> R.string.hiqore_modules32_looks_desc
        ModuleCategory.Sources -> R.string.hiqore_modules32_sources_desc
        ModuleCategory.Packs -> R.string.hiqore_modules32_packs_desc
        ModuleCategory.Integrations -> R.string.hiqore_modules32_integrations_desc
        ModuleCategory.AudioFx -> R.string.hiqore_modules32_audio_fx_desc
        ModuleCategory.Minigames -> R.string.hiqore_modules32_minigames_desc
        else -> label
    }

@Composable
fun ModulesScreen(navController: NavController, viewModel: ModulesViewModel = hiltViewModel()) {
    val entries by viewModel.entries.collectAsState()
    val packs by viewModel.installedPacks.collectAsState()
    val overlay = LocalZoomOutOverlayState.current
    val context = LocalContext.current
    // Count installed modules and packs from the current registry; enabled doesn't imply connected.
    val counts = remember(entries, packs) {
        val byCategory = entries.groupingBy { ModuleCategories.of(it).onHub() }.eachCount()
        byCategory + (ModuleCategory.Packs to packs.size)
    }
    val enabled = remember(entries) { entries.count { it.enabled } }
    val top = WindowInsets.stableStatusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.stableSystemBars.asPaddingValues().calculateBottomPadding()
    val fontScale = LocalDensity.current.fontScale
    val importModules: () -> Unit = {
        overlay.showFindModulesSheet(viewModel = viewModel) { id ->
            navController.navigate(moduleRoute(id))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(qoreAmbientPageColor(Color.Black))) {
        val columns = when {
            fontScale >= 1.4f -> 1
            maxWidth >= 900.dp -> 3
            maxWidth >= 600.dp -> 2
            maxWidth >= 360.dp -> 2
            else -> 1
        }
        if (!LocalQoreAmbientHost.current) QoreAmbientBackdrop(Modifier.matchParentSize())
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1000.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = bottom + 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HubBack { navController.navigateUp() }
            Text(
                stringResource(R.string.hiqore_modules32_title),
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 39.sp,
                letterSpacing = (-0.03).em,
                color = Color.White,
            )
            Text(
                stringResource(R.string.hiqore_modules32_intro),
                fontFamily = InterFontFamily, fontSize = 14.sp, lineHeight = 20.sp,
                color = ModuleGlassText,
            )
            InventoryCard(
                installed = entries.size,
                enabled = enabled,
                packs = packs.size,
                onImport = importModules,
            )
            Text(
                stringResource(R.string.hiqore_modules32_categories),
                fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold,
                fontSize = 19.sp, color = Color.White,
                modifier = Modifier.padding(top = 6.dp),
            )
            // Preserve the existing shelf grouping and every management route.
            HubShelves.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { category ->
                        ShelfTile(
                            category = category,
                            count = counts[category] ?: 0,
                            onClick = { navController.navigate(moduleCategoryRoute(category)) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            ActionCard(
                title = stringResource(R.string.hiqore_modules32_nodes),
                description = stringResource(R.string.hiqore_modules32_nodes_desc),
                leading = { Icon(painterResource(R.drawable.network_node), null, tint = ModuleGlassAccent, modifier = Modifier.size(26.dp)) },
                onClick = { navController.navigate(appManagerRoute()) },
            )
            ActionCard(
                title = stringResource(R.string.hiqore_modules32_guide),
                description = stringResource(R.string.hiqore_modules32_guide_desc),
                leading = { Icon(painterResource(R.drawable.ic_module_zip), null, tint = ModuleGlassAccent, modifier = Modifier.size(26.dp)) },
                onClick = { context.openDevUrl(ModuleDocsUrl) },
            )
        }
    }
}

@Composable
private fun HubBack(onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp)
            .qoreGlassSurface(CircleShape, fallback = ModuleGlassBase)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.arrow_back_ios), stringResource(R.string.back_content_desc), tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun InventoryCard(installed: Int, enabled: Int, packs: Int, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .qoreGlassSurface(RoundedCornerShape(26.dp), fallback = ModuleGlassBase)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF263D29)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.hiqore_mark), null, tint = Color.Unspecified, modifier = Modifier.size(30.dp))
            }
            Text(
                stringResource(R.string.hiqore_modules32_inventory),
                color = Color.White, fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
        }
        Text(
            stringResource(R.string.hiqore_modules32_inventory_counts, installed, enabled, packs),
            fontFamily = InterFontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 23.sp,
            color = ModuleGlassText,
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ModuleGlassAccent)
                .clickable(role = Role.Button, onClick = onImport)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_module_zip), null, tint = Color(0xFF122016), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.hiqore_modules32_import), fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFF122016),
            )
        }
        Text(
            stringResource(R.string.hiqore_modules32_import_hint),
            fontFamily = InterFontFamily, fontSize = 12.sp, lineHeight = 18.sp, color = ModuleGlassText,
        )
    }
}

@Composable
private fun ActionCard(title: String, description: String, leading: @Composable () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 74.dp)
            .qoreGlassSurface(RoundedCornerShape(22.dp), fallback = ModuleGlassBase)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { leading() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White)
            Text(description, fontFamily = InterFontFamily, fontSize = 12.sp, lineHeight = 17.sp, color = ModuleGlassText)
        }
        Icon(painterResource(R.drawable.arrow_back_ios), null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp).rotate(180f))
    }
}

@Composable
private fun ShelfTile(category: ModuleCategory, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .heightIn(min = 146.dp)
            .qoreGlassSurface(RoundedCornerShape(22.dp), fallback = ModuleGlassBase)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF263D29)), contentAlignment = Alignment.Center) {
            Icon(category.icon(), null, tint = category.tint, modifier = Modifier.size(25.dp))
        }
        Text(
            stringResource(category.qoreTitle), fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp, lineHeight = 20.sp, color = Color.White,
        )
        Text(
            stringResource(category.qoreDescription), fontFamily = InterFontFamily, fontSize = 12.sp,
            lineHeight = 17.sp, color = ModuleGlassText,
        )
        Text(
            pluralStringResource(R.plurals.hiqore_modules32_count, count, count),
            fontFamily = InterFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = ModuleGlassAccent,
        )
    }
}

@Composable
private fun ModuleCategory.icon(): Painter = when (this) {
    ModuleCategory.Looks -> painterResource(R.drawable.sparks)
    ModuleCategory.Sources -> rememberVectorPainter(Icons.Rounded.Power)
    ModuleCategory.Packs -> rememberVectorPainter(Icons.Rounded.Inventory2)
    ModuleCategory.Integrations -> painterResource(R.drawable.sync)
    ModuleCategory.AudioFx -> painterResource(R.drawable.graphic_eq)
    ModuleCategory.Minigames -> rememberVectorPainter(Icons.Rounded.SportsEsports)
    else -> painterResource(R.drawable.puzzle)
}

private val ModuleCategory.tint: Color
    get() = if (this == ModuleCategory.Looks) Color(0xFFE6BD4E) else ModuleGlassAccent
