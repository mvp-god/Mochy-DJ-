package com.mochyy.mochymusic.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Snapshot del estado térmico y de ahorro de energía real suministrado por MainActivity
 * (a partir de PowerManager + PlaybackWorkBudget.ThermalRecovery).
 *
 * Corrección C01: reemplaza los valores fijos powerSaver=false y thermalStatus=0.
 */
@Immutable
data class QoreThermalSnapshot(
    val powerSaver: Boolean = false,
    val thermalStatus: Int = 0,
    val highVisualCapability: Boolean = true,
)

val LocalQoreThermalState = staticCompositionLocalOf { QoreThermalSnapshot() }

/**
 * Tokens visuales Signature para HiQore Music 3.4.4.
 *
 * Corrección C05/C07: reutiliza estrictamente los modos Original, Dinámico y AMOLED de
 * [QoreAppearance] sin crear claves duplicadas de color ni un motor de temas paralelo.
 */
object QoreSignatureTokens {
    // Superficies base y acentos contrastados contra QoreAppearance.colors("original")
    val Obsidian = Color(0xFF050907)
    val Forest = Color(0xFF123B29)
    val Emerald = Color(0xFF00D991)
    val Lime = Color(0xFFD5F53B)
    val Pearl = Color(0xFFF3F8F5)

    // Tokens canónicos preservados para compatibilidad con QoreAmbientPolicyTest
    val OriginalDeep = Color(0xFF0B2923)
    val OriginalMid = Color(0xFF337C48)
    val OriginalLime = Color(0xFFB7F322)
    val OriginalWarm = Color(0xFFE9BE50)

    val CardRadius = 22.dp
    val SheetRadius = 28.dp
    val PillRadius = 999.dp
    val GlassBorderWidth = 1.dp

    fun resolvedBackground(appearance: QoreAppearance, pureBlack: Boolean): Color =
        if (pureBlack || appearance.mode.equals("amoled", ignoreCase = true)) {
            Color.Black
        } else {
            Obsidian
        }

    fun resolvedPrimaryAccent(appearance: QoreAppearance, dynamicAccent: Color? = null): Color =
        when {
            appearance.mode.equals("dynamic", ignoreCase = true) && dynamicAccent != null -> dynamicAccent
            appearance.mode.equals("amoled", ignoreCase = true) -> Emerald
            else -> Emerald
        }

    fun resolvedSecondaryAccent(appearance: QoreAppearance): Color =
        if (appearance.mode.equals("original", ignoreCase = true)) OriginalLime else Lime

    fun signatureHeroBrush(appearance: QoreAppearance, pureBlack: Boolean): Brush {
        val base = resolvedBackground(appearance, pureBlack)
        return Brush.verticalGradient(
            colors = listOf(
                if (pureBlack) Color.Black else Forest.copy(alpha = 0.42f),
                base,
                base,
            ),
        )
    }
}

@Immutable
data class QoreSignaturePaletteTokens(
    val primary: Color,
    val accent: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val borderSubtle: Color,
    private val appearance: QoreAppearance,
) {
    fun heroGradient(): Brush = QoreSignatureTokens.signatureHeroBrush(
        appearance = appearance,
        pureBlack = appearance.mode.equals("amoled", ignoreCase = true),
    )
}

@Composable
fun rememberQoreSignatureTokens(): QoreSignaturePaletteTokens {
    val appearance = LocalQoreAppearance.current
    val dynamicSeed = if (appearance.mode.equals("dynamic", ignoreCase = true)) LocalQoreAmbientSeed.current else null
    return remember(appearance.mode, dynamicSeed) {
        val baseSurface = QoreSignatureTokens.resolvedBackground(
            appearance = appearance,
            pureBlack = appearance.mode.equals("amoled", ignoreCase = true),
        )
        QoreSignaturePaletteTokens(
            primary = QoreSignatureTokens.resolvedPrimaryAccent(appearance, dynamicSeed),
            accent = QoreSignatureTokens.resolvedSecondaryAccent(appearance),
            surface = if (appearance.mode.equals("amoled", ignoreCase = true)) Color.Black else Color(0xFF0E1B15),
            textPrimary = QoreSignatureTokens.Pearl,
            textSecondary = QoreSignatureTokens.Pearl.copy(alpha = 0.68f),
            borderSubtle = Color.White.copy(alpha = 0.14f),
            appearance = appearance,
        )
    }
}
