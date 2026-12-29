package app.semplice.player.playback

import androidx.media3.common.PlaybackException
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue

enum class PlaybackProblem {
    ACCESS, MISSING, OFFLINE, SOURCE, FORMAT, OUTPUT, CONNECTION, OTHER,
    LOGIN, VERIFY, REGION, RESTRICTED, RATE_LIMITED, PROTOCOL, UNAVAILABLE, TIMEOUT, FILE_LIMIT
}

/** MediaController can lose the concrete IOException type across Binder. Share only a local,
 * timestamped category, never a URL, exception string or response body. */
internal data class StreamFailure(val mediaId: String, val timestampMs: Long, val problem: PlaybackProblem)

internal fun streamFailure(mediaId: String?, error: PlaybackException): StreamFailure? {
    if (mediaId == null || !mediaId.startsWith("plugin:")) return null
    val issue = generateSequence<Throwable>(error) { it.cause }.take(10)
        .filterIsInstance<PluginFailure>().firstOrNull()?.issue ?: return null
    val problem = when (issue) {
        PluginIssue.LIMIT -> PlaybackProblem.RATE_LIMITED
        PluginIssue.TIMEOUT -> PlaybackProblem.TIMEOUT
        PluginIssue.VERIFY -> PlaybackProblem.VERIFY
        PluginIssue.RESTRICTED -> PlaybackProblem.RESTRICTED
        PluginIssue.LOGIN -> PlaybackProblem.LOGIN
        PluginIssue.REGION -> PlaybackProblem.REGION
        PluginIssue.PROTOCOL -> PlaybackProblem.PROTOCOL
        PluginIssue.UNAVAILABLE -> PlaybackProblem.UNAVAILABLE
        PluginIssue.NETWORK -> PlaybackProblem.OFFLINE
        PluginIssue.FILE_LIMIT -> PlaybackProblem.FILE_LIMIT
        else -> PlaybackProblem.SOURCE
    }
    return StreamFailure(mediaId, error.timestampMs, problem)
}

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
