package com.mochyy.mochymusic.ui.screens.setup.hiqore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.LyraEmblem
import com.mochyy.mochymusic.ui.component.LyraVisualState
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreNestedGlassWell
import com.mochyy.mochymusic.ui.theme.rememberQoreSignatureTokens

/**
 * Presentation of Lyra inside the HiQore 3.4.4 onboarding flow.
 *
 * Reuses the real [LyraEmblem] and [LyraVisualState] enum directly without modifying
 * Fish Audio, Android TTS, recommendation engines, personality banks, or audio capture.
 */
@Composable
internal fun QoreLyraIntroCard(
    modifier: Modifier = Modifier,
    liveState: LyraVisualState? = null,
) {
    val tokens = rememberQoreSignatureTokens()
    var previewState by remember { mutableStateOf(LyraVisualState.Idle) }
    val activeState = liveState ?: previewState

    val states = remember {
        listOf(
            LyraVisualState.Idle to R.string.hiqore_lyra_state_idle,
            LyraVisualState.Listening to R.string.hiqore_lyra_state_listening,
            LyraVisualState.Thinking to R.string.hiqore_lyra_state_thinking,
            LyraVisualState.Speaking to R.string.hiqore_lyra_state_speaking,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .qoreGlassSurface(
                shape = RoundedCornerShape(26.dp),
                fallback = tokens.surface,
                area = QoreGlassArea.Cards,
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .qoreNestedGlassWell(
                    shape = RoundedCornerShape(56.dp),
                    fallback = tokens.surface,
                    selected = activeState != LyraVisualState.Idle,
                ),
            contentAlignment = Alignment.Center,
        ) {
            LyraEmblem(
                state = activeState,
                modifier = Modifier.size(76.dp),
                preparing = activeState == LyraVisualState.Thinking,
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = stringResource(R.string.hiqore_lyra_intro_title),
            fontFamily = InterFontFamily,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary,
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = stringResource(R.string.hiqore_lyra_intro_desc),
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = tokens.textSecondary,
        )

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            states.forEach { (state, labelRes) ->
                val isSelected = activeState == state
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .qoreNestedGlassWell(
                            shape = RoundedCornerShape(14.dp),
                            fallback = tokens.surface,
                            selected = isSelected,
                        )
                        .semantics { selected = isSelected }
                        .clickable(enabled = liveState == null, role = Role.Tab) {
                            previewState = state
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) tokens.accent else tokens.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
