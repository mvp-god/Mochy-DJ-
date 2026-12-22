// First onboarding page: HiQore Music 3.4.4 Signature Welcome experience.

package com.mochyy.mochymusic.ui.screens.setup

import androidx.compose.runtime.Composable
import com.mochyy.mochymusic.ui.screens.setup.hiqore.QoreSignatureWelcome

@Composable
fun WelcomeStep(isHiding: Boolean, onNext: () -> Unit) {
    QoreSignatureWelcome(
        isHiding = isHiding,
        onNext = onNext,
    )
}
