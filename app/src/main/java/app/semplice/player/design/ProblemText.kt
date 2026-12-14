package app.semplice.player.design

import app.semplice.player.R
import app.semplice.player.ai.*

internal val Exception.aiMessage get() = when ((this as? AiFailure)?.issue) {
    AiIssue.CONFIGURATION -> R.string.ai_configure_first
    AiIssue.AUTHENTICATION -> R.string.ai_auth_error
    AiIssue.RATE_LIMIT -> R.string.ai_rate_limit
    AiIssue.PROTOCOL -> R.string.ai_protocol_error
    AiIssue.CHANGED -> R.string.ai_changed
    AiIssue.DISABLED -> R.string.ai_disabled
    AiIssue.AUDIO -> R.string.ai_audio_unavailable
    AiIssue.AUDIO_CONFIGURATION -> R.string.ai_audio_configure
    AiIssue.SOURCE -> R.string.ai_source_error
    else -> R.string.ai_network_error
}
