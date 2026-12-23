package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.screens.audiolab.LabColors

@Composable
internal fun NativeAnalysisInfo() {
    Spacer(Modifier.height(18.dp))
    Column(Modifier.padding(horizontal = 6.dp)) {
        Text(stringResource(R.string.native_analysis_title), fontSize = 16.sp, color = LabColors.Primary)
        Text(stringResource(R.string.native_analysis_desc), fontSize = 12.sp, color = LabColors.Secondary)
        Text(stringResource(R.string.native_analysis_budget), fontSize = 12.sp, color = LabColors.Secondary)
    }
}
