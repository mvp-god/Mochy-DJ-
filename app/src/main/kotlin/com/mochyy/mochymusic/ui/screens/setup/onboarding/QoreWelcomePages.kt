package com.mochyy.mochymusic.ui.screens.setup.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.QoreAudioProfile
import com.mochyy.mochymusic.constants.QoreAudioProfileKey
import com.mochyy.mochymusic.playback.dj.DjVoice
import com.mochyy.mochymusic.ui.theme.QoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreModeKey
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.ui.theme.colors
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.utils.rememberPreference

@Composable
private fun QoreWelcomeMark() {
    Box(Modifier.size(96.dp).qoreGlassSurface(RoundedCornerShape(28.dp), Onb.Card),
        contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.hiqore_mark), contentDescription = null,
            modifier = Modifier.size(68.dp))
    }
}

@Composable
private fun QoreIntroCard(title: String, body: String) {
    Column(Modifier.fillMaxWidth().qoreGlassSurface(RoundedCornerShape(20.dp), Onb.Card)
        .padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, color = Onb.Title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(body, color = Onb.Subtitle, fontSize = 15.sp)
    }
}

@Composable
internal fun QoreWelcomePage(isLeaving: Boolean, onNext: () -> Unit) {
    OnboardingPage(
        badge = { QoreWelcomeMark() },
        title = stringResource(R.string.qore_welcome_title),
        subtitle = stringResource(R.string.qore_welcome_subtitle),
        modifier = Modifier.background(Brush.verticalGradient(listOf(Color(0xFF163F32), Onb.Page))),
        footer = { OnbButton(stringResource(R.string.onb_next), onNext, enabled = !isLeaving) },
    ) {
        QoreIntroCard(stringResource(R.string.qore_welcome_sound), stringResource(R.string.qore_welcome_sound_desc))
        Spacer(Modifier.height(12.dp))
        QoreIntroCard(stringResource(R.string.qore_welcome_visual), stringResource(R.string.qore_welcome_visual_desc))
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.qore_welcome_credit), color = Onb.Subtitle, fontSize = 13.sp)
    }
}

@Composable
private fun QoreSelection(title: String, body: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().qoreGlassSurface(RoundedCornerShape(18.dp), Onb.Card)
        .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Onb.Title, fontWeight = FontWeight.SemiBold)
            if (body != null) Text(body, color = Onb.Subtitle, fontSize = 13.sp)
        }
        RadioButton(selected, onClick = null)
    }
}

@Composable
internal fun QoreSetupPreferencesPage(onContinue: () -> Unit) {
    val (audio, setAudio) = rememberPreference(QoreAudioProfileKey, QoreAudioProfile.IMMERSIVE_DJ.name)
    val (mode, setMode) = rememberPreference(QoreModeKey, "original")
    val selectedAudio = QoreAudioProfile.fromPreference(audio)
    val selectedMode = QoreWelcomePolicy.visualMode(mode)
    OnboardingPage(
        badge = { QoreWelcomeMark() },
        title = stringResource(R.string.qore_setup_preferences_title),
        subtitle = stringResource(R.string.qore_setup_preferences_desc),
        footer = { OnbButton(stringResource(R.string.onb_next), onContinue) },
    ) {
        Text(stringResource(R.string.qore_audio_profiles), color = Onb.Title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QoreAudioProfile.entries.forEach { profile ->
                val (title, description) = when (profile) {
                    QoreAudioProfile.STUDIO_PURE -> R.string.qore_profile_pure to R.string.qore_profile_pure_desc
                    QoreAudioProfile.IMMERSIVE_DJ -> R.string.qore_profile_dj to R.string.qore_profile_dj_desc
                    QoreAudioProfile.ADAPTIVE_HIFI -> R.string.qore_profile_adaptive to R.string.qore_profile_adaptive_desc
                    QoreAudioProfile.ENERGY_SAVER -> R.string.qore_profile_energy to R.string.qore_profile_energy_desc
                }
                QoreSelection(stringResource(title), stringResource(description), selectedAudio == profile) { setAudio(profile.name) }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.qore_welcome_visual), color = Onb.Title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val preview = remember(selectedMode) { QoreAppearance(mode = selectedMode).colors(Color(0xFF826CBB)) }
        Box(Modifier.fillMaxWidth().height(86.dp)
            .background(Brush.horizontalGradient(listOf(preview.surface, preview.glow)), RoundedCornerShape(18.dp))
            .padding(12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(48.dp)
                .qoreGlassSurface(RoundedCornerShape(24.dp), preview.surface),
                contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.qore_setup_preview), color = preview.accent, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QoreWelcomePolicy.visualModes.forEach { choice ->
                val label = when (choice) {
                    "dynamic" -> R.string.qore_setup_dynamic
                    "amoled" -> R.string.qore_setup_amoled
                    "cinema" -> R.string.qore_setup_cinema
                    else -> R.string.qore_setup_original
                }
                QoreSelection(stringResource(label), null, selectedMode == choice) { setMode(choice) }
            }
        }
    }
}

@Composable
internal fun QoreLyraSetupPage(onContinue: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { DjVoice.prefs(context) }
    val (audio) = rememberPreference(QoreAudioProfileKey, QoreAudioProfile.IMMERSIVE_DJ.name)
    val audioAllows = QoreAudioProfile.fromPreference(audio).allowLyra
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean("enabled", false)) }
    OnboardingPage(
        badge = { QoreWelcomeMark() },
        title = stringResource(R.string.qore_welcome_lyra_title),
        subtitle = stringResource(R.string.qore_welcome_lyra_desc),
        footer = {
            OnbButton(stringResource(R.string.onb_next), onContinue)
            OnbButton(stringResource(R.string.onb_skip), onContinue, style = OnbButtonStyle.Secondary)
        }
    ) {
        QoreIntroCard(stringResource(R.string.qore_lyra_example_title), stringResource(R.string.qore_lyra_example_desc))
        Spacer(Modifier.height(12.dp))
        if (!audioAllows) Text(stringResource(R.string.qore_lyra_profile_warning), color = Onb.Subtitle)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QoreSelection(stringResource(R.string.qore_lyra_enable), null, enabled) {
                enabled = true
                prefs.edit().putBoolean("enabled", true).apply()
            }
            QoreSelection(stringResource(R.string.qore_lyra_disable), null, !enabled) {
                enabled = false
                prefs.edit().putBoolean("enabled", false).apply()
            }
        }
    }
}

@Composable
internal fun QoreTutorialPage(onFinish: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    OnboardingPage(
        badge = { QoreWelcomeMark() },
        title = stringResource(R.string.qore_tour_title),
        subtitle = stringResource(R.string.qore_tour_desc),
        footer = {
            OnbButton(stringResource(if (open) R.string.qore_tour_finish else R.string.qore_tour_show),
                if (open) onFinish else ({ open = true }))
            OnbButton(stringResource(R.string.onb_skip), onFinish, style = OnbButtonStyle.Secondary)
        },
    ) {
        if (open) {
            QoreIntroCard(stringResource(R.string.qore_tour_player), stringResource(R.string.qore_tour_player_desc))
            Spacer(Modifier.height(10.dp))
            QoreIntroCard(stringResource(R.string.qore_tour_lyra), stringResource(R.string.qore_tour_lyra_desc))
            Spacer(Modifier.height(10.dp))
            QoreIntroCard(stringResource(R.string.qore_tour_settings), stringResource(R.string.qore_tour_settings_desc))
        }
    }
}
