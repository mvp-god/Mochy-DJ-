package com.mochyy.mochymusic.ui.screens.setup.onboarding

/** Same persisted appearance values as the native appearance panel. */
internal object QoreWelcomePolicy {
    val visualModes = listOf("original", "dynamic", "amoled", "cinema")
    fun visualMode(saved: String?): String = saved?.takeIf { it in visualModes } ?: "original"
}
