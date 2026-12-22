package com.mochyy.mochymusic.ui.screens.settings.hiqore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.ui.theme.CircleShape
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface

/**
 * Hub unificado de las 11 categorías de configuración de HiQore Music 3.4.4.
 * Reutiliza [qoreGlassSurface] y abre exclusivamente destinos reales registrados.
 */
@Composable
fun QoreUnifiedSettingsHub(
    selectedRoute: String?,
    onOpenRoute: (String) -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalQoreAppearance.current
    val accent = QoreSignatureTokens.resolvedPrimaryAccent(appearance)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        QoreSettingsCatalog.categories.forEach { category ->
            val isSelected = !category.opensAboutSheet && selectedRoute == category.route
            val baseColor = if (isSelected) {
                QoreSignatureTokens.Forest.copy(alpha = 0.85f)
            } else {
                Color(0xFF161A18)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .qoreGlassSurface(RoundedCornerShape(20.dp), baseColor)
                    .then(
                        if (isSelected) {
                            Modifier.border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable {
                        if (category.opensAboutSheet) onOpenAbout() else onOpenRoute(category.route)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(QoreSignatureTokens.Forest.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(category.iconRes),
                        contentDescription = null,
                        tint = if (category.id == "about_hiqore") Color.Unspecified else accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(13.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(category.titleRes),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = QoreSignatureTokens.Pearl,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(category.subtitleRes),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        color = QoreSignatureTokens.Pearl.copy(alpha = 0.62f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
