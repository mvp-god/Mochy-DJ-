package com.mochyy.mochymusic.ui.player.video

import androidx.compose.runtime.Immutable
import androidx.media3.common.PlaybackException

enum class QoreVisualErrorCategory {
    CONNECTION,
    SOURCE,
    DECODER,
    SURFACE,
    LIFECYCLE,
    UNKNOWN,
}

enum class QoreVisualRecoveryAction {
    STEP_DOWN_QUALITY,
    RECOVER_ONCE,
    FALLBACK_TO_ARTWORK,
    IGNORE_STALE_LIFECYCLE,
}

@Immutable
data class QoreVisualErrorDecision(
    val category: QoreVisualErrorCategory,
    val errorCode: Int,
    val action: QoreVisualRecoveryAction,
    val fallbackReason: String?,
)

/**
 * Clasificador y política acotada de recuperación para errores de video Media3.
 * Atiende directamente los 4 video_player_errors observados en 3.4.3.2 sin provocar bucles
 * infinitos de recarga ni interrumpir jamás el audio, CrossMix o Lyra.
 */
object QoreVisualErrorRecovery {
    const val MaxRecoveryAttempts = 2

    fun classify(
        errorCode: Int,
        surfaceAttached: Boolean = true,
        sessionReleased: Boolean = false,
    ): QoreVisualErrorCategory {
        if (sessionReleased) return QoreVisualErrorCategory.LIFECYCLE
        if (!surfaceAttached && (
                errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
                    errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED ||
                    errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                )
        ) {
            return QoreVisualErrorCategory.SURFACE
        }
        return when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> QoreVisualErrorCategory.CONNECTION

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> QoreVisualErrorCategory.SOURCE

            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> QoreVisualErrorCategory.DECODER

            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED -> QoreVisualErrorCategory.SURFACE

            else -> QoreVisualErrorCategory.UNKNOWN
        }
    }

    fun decide(
        errorCode: Int,
        recoveryAttemptsSoFar: Int,
        canStepDownQuality: Boolean,
        surfaceAttached: Boolean,
        sessionReleased: Boolean,
    ): QoreVisualErrorDecision {
        val category = classify(errorCode, surfaceAttached, sessionReleased)
        return when (category) {
            QoreVisualErrorCategory.LIFECYCLE -> QoreVisualErrorDecision(
                category = category,
                errorCode = errorCode,
                action = QoreVisualRecoveryAction.IGNORE_STALE_LIFECYCLE,
                fallbackReason = null,
            )
            QoreVisualErrorCategory.DECODER -> {
                if (canStepDownQuality) {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.STEP_DOWN_QUALITY, null)
                } else {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, "DECODER_EXHAUSTED")
                }
            }
            QoreVisualErrorCategory.SURFACE -> {
                if (recoveryAttemptsSoFar < 1 && surfaceAttached) {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.RECOVER_ONCE, null)
                } else {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, "SURFACE_DETACHED_OR_UNAVAILABLE")
                }
            }
            QoreVisualErrorCategory.CONNECTION -> {
                if (recoveryAttemptsSoFar < MaxRecoveryAttempts) {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.RECOVER_ONCE, null)
                } else {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, "CONNECTION_RETRIES_EXHAUSTED")
                }
            }
            QoreVisualErrorCategory.SOURCE -> QoreVisualErrorDecision(
                category = category,
                errorCode = errorCode,
                action = QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK,
                fallbackReason = "SOURCE_UNPLAYABLE",
            )
            QoreVisualErrorCategory.UNKNOWN -> {
                if (recoveryAttemptsSoFar < 1) {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.RECOVER_ONCE, null)
                } else {
                    QoreVisualErrorDecision(category, errorCode, QoreVisualRecoveryAction.FALLBACK_TO_ARTWORK, "UNKNOWN_ERROR_FALLBACK")
                }
            }
        }
    }
}
