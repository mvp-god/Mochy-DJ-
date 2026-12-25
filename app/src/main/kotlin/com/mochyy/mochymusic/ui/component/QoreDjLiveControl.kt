package com.mochyy.mochymusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.CrossmixDjPreviousProfileKey
import com.mochyy.mochymusic.constants.CrossmixProfileKey
import com.mochyy.mochymusic.crossmix.CrossmixProfile
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.utils.rememberPreference

/**
 * Compact, accessible one-tap Qore Live DJ toggle using existing Liquid Glass
 * material (zero shader or optical engine changes). Synced directly with
 * [CrossmixProfileKey] in Audio Lab and restores the previous profile on exit.
 */
@Composable
internal fun QoreDjLivePill(
    blockedReason: String? = null,
    modifier: Modifier = Modifier,
) {
    val (savedProfile, setProfile) = rememberPreference(CrossmixProfileKey, CrossmixProfile.Original.name)
    val (previousProfile, setPreviousProfile) = rememberPreference(CrossmixDjPreviousProfileKey, CrossmixProfile.Original.name)
    val active = CrossmixProfile.from(savedProfile) == CrossmixProfile.Performance
    val description = when {
        blockedReason != null -> blockedReason
        active -> stringResource(R.string.qore_dj_live_on)
        else -> stringResource(R.string.qore_dj_live_off)
    }

    Row(
        modifier = modifier
            .qoreNestedGlassWell(
                shape = CircleShape,
                fallback = if (active) Color(0xFF1F4B35) else Color(0xFF1E2226),
                area = QoreGlassArea.Player,
                selected = active,
            )
            .semantics {
                role = Role.Switch
                selected = active
                contentDescription = description
            }
            .clickable(enabled = blockedReason == null) {
                if (active) {
                    val restore = CrossmixProfile.from(previousProfile)
                        .takeIf { it != CrossmixProfile.Performance } ?: CrossmixProfile.Original
                    setProfile(restore.name)
                } else {
                    val current = CrossmixProfile.from(savedProfile)
                    if (current != CrossmixProfile.Performance) setPreviousProfile(current.name)
                    setProfile(CrossmixProfile.Performance.name)
                }
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.equalizer),
            contentDescription = null,
            tint = if (active) Color(0xFFB7F322) else Color.White.copy(alpha = if (blockedReason == null) 0.85f else 0.45f),
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.qore_dj_live_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) Color(0xFFB7F322) else Color.White.copy(alpha = if (blockedReason == null) 0.90f else 0.45f),
            maxLines = 1,
        )
    }
}
