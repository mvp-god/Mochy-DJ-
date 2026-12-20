package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.PopupSheetHandle
import com.mochyy.mochymusic.ui.component.PopupSheetState
import com.mochyy.mochymusic.ui.component.SheetLabel
import com.mochyy.mochymusic.ui.component.SheetOptionRow
import com.mochyy.mochymusic.ui.component.sheetHandleRoom
import com.mochyy.mochymusic.ui.player.SignatureBackdropMode
import com.mochyy.mochymusic.ui.player.menu.labelRes
import com.mochyy.mochymusic.ui.utils.stableSystemBars

/** Settings uses its own overlay host, but shares the player's source-order mode and labels. */
internal fun PopupSheetState.showCoverStudioModeSheet(
    selected: SignatureBackdropMode,
    onSelect: (SignatureBackdropMode) -> Unit,
) {
    var sheet: PopupSheetHandle? = null
    sheet = showWithHandle {
        val navBottom = WindowInsets.stableSystemBars.asPaddingValues().calculateBottomPadding()
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(top = sheetHandleRoom(), bottom = 12.dp + navBottom),
        ) {
            SheetLabel(stringResource(R.string.qore_cover_studio_mode))
            for (mode in SignatureBackdropMode.entries) {
                SheetOptionRow(
                    title = stringResource(mode.labelRes()),
                    onClick = { onSelect(mode); sheet?.dismiss() },
                    leading = { ChoiceMark(mode == selected) },
                )
            }
        }
    }
}
