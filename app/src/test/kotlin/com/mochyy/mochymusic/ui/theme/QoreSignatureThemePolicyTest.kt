package com.mochyy.mochymusic.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class QoreSignatureThemePolicyTest {

    @Test
    fun originalModePreservesExistingBrandTokens() {
        assertEquals(Color(0xFF0B2923), QoreSignatureTokens.OriginalDeep)
        assertEquals(Color(0xFF337C48), QoreSignatureTokens.OriginalMid)
        assertEquals(Color(0xFFB7F322), QoreSignatureTokens.OriginalLime)
        assertEquals(Color(0xFFE9BE50), QoreSignatureTokens.OriginalWarm)
    }

    @Test
    fun amoledModeResolvesPureBlackBackground() {
        val amoled = QoreAppearance(mode = "amoled")
        assertEquals(Color.Black, QoreSignatureTokens.resolvedBackground(amoled, pureBlack = false))
        assertEquals(Color.Black, QoreSignatureTokens.resolvedBackground(QoreAppearance(mode = "original"), pureBlack = true))
    }

    @Test
    fun dynamicModeUsesArtworkAccentWhenAvailable() {
        val dynamic = QoreAppearance(mode = "dynamic")
        val customAccent = Color(0xFF4488FF)
        assertEquals(customAccent, QoreSignatureTokens.resolvedPrimaryAccent(dynamic, customAccent))
        assertNotEquals(customAccent, QoreSignatureTokens.resolvedPrimaryAccent(QoreAppearance(mode = "original"), customAccent))
    }
}
