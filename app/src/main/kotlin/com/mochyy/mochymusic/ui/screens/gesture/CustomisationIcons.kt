package com.mochyy.mochymusic.ui.screens.gesture

import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.screens.audiolab.LabColors

/** One approved launcher identity. Legacy alias IDs are retained solely for upgrade migration. */
@Composable
internal fun IconsSection() {
    Column(
        modifier = Modifier.fillMaxWidth().qoreGlassSurface(CardShape, LabColors.Card, lightweight = true)
            .padding(CardTextInset),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.customise_icons), style = CardLabelStyle, color = Color.White)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Image(
                painter = painterResource(R.drawable.hiqore_foreground),
                contentDescription = stringResource(R.string.hiqore_app_icon_name),
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(18.dp))
                    .background(colorResource(R.color.hiqore_icon_background)),
            )
            Column {
                Text("HiQore Music", style = CardLabelStyle, color = Color.White)
                Text(stringResource(R.string.hiqore_app_icon_only), style = CaptionStyle, color = Color.White.copy(alpha = 0.62f))
            }
        }
    }
}
