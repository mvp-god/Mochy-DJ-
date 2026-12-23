package com.mochyy.mochymusic.ui.screens.setup.onboarding

import org.junit.Assert.*
import org.junit.Test

class QoreWelcomePolicyTest {
    @Test fun visualModesUseExistingPersistedValues() {
        assertEquals(listOf("original", "dynamic", "amoled", "cinema"), QoreWelcomePolicy.visualModes)
    }
    @Test fun establishedChoicesSurviveOnboarding() {
        QoreWelcomePolicy.visualModes.forEach { assertEquals(it, QoreWelcomePolicy.visualMode(it)) }
    }
    @Test fun missingAndUnknownValuesUseOriginalPreview() {
        assertEquals("original", QoreWelcomePolicy.visualMode(null))
        assertEquals("original", QoreWelcomePolicy.visualMode("unrecognized"))
    }
}
