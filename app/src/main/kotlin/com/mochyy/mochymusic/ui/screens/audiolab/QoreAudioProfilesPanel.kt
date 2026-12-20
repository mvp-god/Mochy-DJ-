package com.mochyy.mochymusic.ui.screens.audiolab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.QoreAudioProfile
import com.mochyy.mochymusic.constants.QoreAudioProfileKey
import com.mochyy.mochymusic.playback.StreamDetails
import com.mochyy.mochymusic.playback.StreamFacts
import com.mochyy.mochymusic.playback.StreamInspector
import com.mochyy.mochymusic.playback.audio.pass.AudioPass
import com.mochyy.mochymusic.ui.theme.InterFontFamily
import com.mochyy.mochymusic.utils.rememberEnumPreference
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun QoreAudioProfilesPanel() {
    val (profile, onProfile) = rememberEnumPreference(QoreAudioProfileKey, QoreAudioProfile.IMMERSIVE_DJ)
    LabSheetTitle(stringResource(R.string.qore_audio_profiles))
    LabGroup {
        QoreAudioProfile.entries.forEach { option ->
            val (title, desc) = when (option) {
                QoreAudioProfile.STUDIO_PURE -> R.string.qore_profile_pure to R.string.qore_profile_pure_desc
                QoreAudioProfile.IMMERSIVE_DJ -> R.string.qore_profile_dj to R.string.qore_profile_dj_desc
                QoreAudioProfile.ADAPTIVE_HIFI -> R.string.qore_profile_adaptive to R.string.qore_profile_adaptive_desc
                QoreAudioProfile.ENERGY_SAVER -> R.string.qore_profile_energy to R.string.qore_profile_energy_desc
            }
            QualityRow(stringResource(title), stringResource(desc), profile == option, enabled = true) { onProfile(option) }
        }
    }
    ProfileNote(stringResource(R.string.qore_profile_footnote))
}

/** Shares the existing service inspector; no second decoder, device monitor or PCM polling. */
@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun QoreLiveAudioDiagnostics() {
    val connection = LocalPlayerConnection.current ?: return
    val service = connection.service
    val player by service.playerFlow.collectAsState()
    val now by connection.mediaMetadata.collectAsState()
    val live by remember(player) {
        player?.let(service::inspectorOf)?.details ?: MutableStateFlow(StreamDetails())
    }.collectAsState()
    val details = if (now?.id != null && live.mediaId == now?.id) live else StreamDetails()
    val devices by service.audioOutputs.devices.collectAsState()
    val mixer by service.audioOutputs.mixer.collectAsState()
    val pass by service.audioPass.status.collectAsState()
    val casting by remember(service) { service.castConnectionHandler?.isCasting ?: MutableStateFlow(false) }.collectAsState()
    val device = devices.firstOrNull { it.isActive }
    val direct = (pass as? AudioPass.Status.Playing).takeIf { !casting && now != null }
    val unknown = stringResource(R.string.qore_diag_unknown)
    val source = listOfNotNull(
        StreamFacts.codecOf(details.sampleMime, details.codecs),
        rateLabel(details.sampleRate),
        bitLabel(details.sourceBitDepth),
    ).joinToString(" · ").ifBlank { unknown }
    val decoded = listOfNotNull(
        rateLabel(details.decodedSampleRate),
        encodingLabel(details.decodedEncoding),
    ).joinToString(" · ").ifBlank { unknown }
    val output = when {
        casting -> stringResource(R.string.qore_diag_cast)
        direct != null -> listOfNotNull(direct.via.name, rateLabel(direct.sampleRate), bitLabel(direct.bits)).joinToString(" · ")
        else -> listOfNotNull(rateLabel(details.outputSampleRate), encodingLabel(details.outputEncoding)).joinToString(" · ").ifBlank { unknown }
    }
    LabSheetTitle(stringResource(R.string.qore_audio_diagnostics))
    LabGroup {
        if (now == null) DiagnosticLine(stringResource(R.string.qore_diag_no_playback), unknown)
        else {
            DiagnosticLine(stringResource(R.string.qore_diag_source), source)
            DiagnosticLine(stringResource(R.string.qore_diag_decoded), decoded)
            DiagnosticLine(stringResource(R.string.qore_diag_output), output)
        }
        if (!casting) {
            DiagnosticLine(stringResource(R.string.qore_diag_route), direct?.device ?: device?.let { it.name.ifBlank { it.kind.name } } ?: unknown)
            DiagnosticLine(
                stringResource(R.string.qore_diag_capability),
                device?.let { route ->
                    listOfNotNull(
                        rateLabel(route.maxSampleRate),
                        route.bitDepths.takeIf { it.isNotEmpty() }?.joinToString("/") { it.toString() },
                    ).joinToString(" · ").ifBlank { unknown }
                } ?: unknown,
            )
            mixer?.let { config ->
                val mode = if (config.bitPerfect) stringResource(R.string.qore_diag_bitperfect_requested) else null
                DiagnosticLine(
                    stringResource(R.string.qore_diag_mixer),
                    listOfNotNull(mode, rateLabel(config.sampleRate), encodingLabel(config.encoding)).joinToString(" · "),
                )
            }
        }
    }
    ProfileNote(stringResource(R.string.qore_diag_footnote))
}

@Composable private fun rateLabel(rate: Int?) = rate?.takeIf { it > 0 }?.let { stringResource(R.string.qore_diag_rate, it) }
@Composable private fun bitLabel(bits: Int?) = bits?.takeIf { it > 0 }?.let { stringResource(R.string.qore_diag_bits, it) }
@Composable private fun encodingLabel(encoding: Int?) =
    if (encoding == C.ENCODING_PCM_FLOAT) stringResource(R.string.qore_diag_pcm_float)
    else bitLabel(encoding?.let { StreamInspector.bitDepthOf(it) })

@Composable
private fun DiagnosticLine(label: String, value: String) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(label, color = LabColors.Secondary, fontFamily = InterFontFamily, fontSize = 12.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, color = LabColors.Primary, fontFamily = InterFontFamily, fontSize = 14.sp)
    }
}

@Composable
private fun ProfileNote(note: String) {
    Text(note, color = LabColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp,
        fontFamily = InterFontFamily, modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp))
}
