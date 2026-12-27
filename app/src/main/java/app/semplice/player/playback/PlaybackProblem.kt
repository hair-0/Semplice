package app.semplice.player.playback

import androidx.media3.common.PlaybackException

enum class PlaybackProblem { ACCESS, MISSING, OFFLINE, SOURCE, FORMAT, OUTPUT, CONNECTION, OTHER }

internal fun playbackProblem(code: Int, streaming: Boolean): PlaybackProblem = when (code) {
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION, PlaybackException.ERROR_CODE_PERMISSION_DENIED ->
        if (streaming) PlaybackProblem.SOURCE else PlaybackProblem.ACCESS
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
        if (streaming) PlaybackProblem.SOURCE else PlaybackProblem.MISSING
    PlaybackException.ERROR_CODE_TIMEOUT, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlaybackProblem.OFFLINE
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED, PlaybackException.ERROR_CODE_NOT_AVAILABLE_IN_REGION,
    PlaybackException.ERROR_CODE_REMOTE_ERROR -> PlaybackProblem.SOURCE
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
        PlaybackProblem.FORMAT
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ->
        PlaybackProblem.OUTPUT
    PlaybackException.ERROR_CODE_DISCONNECTED -> PlaybackProblem.CONNECTION
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> if (streaming) PlaybackProblem.SOURCE else PlaybackProblem.OTHER
    else -> PlaybackProblem.OTHER
}
