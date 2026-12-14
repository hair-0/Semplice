package app.semplice.player.ai

import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
internal enum class AiProtocol(val defaultBase: String, val label: String) {
    OPENAI("https://api.openai.com/v1", "OpenAI-compatible"),
    ANTHROPIC("https://api.anthropic.com/v1", "Anthropic"),
}

@Serializable
internal enum class AiVendor(val label: String, val protocol: AiProtocol, val endpoint: String) {
    OPENAI("OpenAI", AiProtocol.OPENAI, "https://api.openai.com/v1"),
    ANTHROPIC("Anthropic", AiProtocol.ANTHROPIC, "https://api.anthropic.com/v1"),
    GEMINI("Google Gemini", AiProtocol.OPENAI, "https://generativelanguage.googleapis.com/v1beta/openai"),
    DEEPSEEK("DeepSeek", AiProtocol.OPENAI, "https://api.deepseek.com/chat/completions"),
    OPENROUTER("OpenRouter", AiProtocol.OPENAI, "https://openrouter.ai/api/v1"),
    KIMI("Kimi", AiProtocol.OPENAI, "https://api.moonshot.cn/v1"),
    QWEN("Qwen · 通义千问", AiProtocol.OPENAI, "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    CUSTOM_OPENAI("OpenAI-compatible", AiProtocol.OPENAI, ""),
    CUSTOM_ANTHROPIC("Anthropic-compatible", AiProtocol.ANTHROPIC, "");

    companion object {
        fun native(protocol: AiProtocol) = if (protocol == AiProtocol.OPENAI) OPENAI else ANTHROPIC
        fun recognize(protocol: AiProtocol, endpoint: String): AiVendor = entries.firstOrNull {
            it.protocol == protocol && it.endpoint.isNotEmpty() &&
                runCatching { apiEndpoint(it.endpoint, protocol) == apiEndpoint(endpoint, protocol) }.getOrDefault(false)
        } ?: if (protocol == AiProtocol.OPENAI) CUSTOM_OPENAI else CUSTOM_ANTHROPIC
    }
}

@Serializable
internal data class AiProfile(val protocol: AiProtocol, val base: String, val model: String, val key: String,
    val vendor: AiVendor = AiVendor.native(protocol), val speech: SpeechService? = null) {
    override fun toString() = "AiProfile(protocol=$protocol, configured=true)"
}
internal data class AiProfileInfo(val protocol: AiProtocol, val base: String = protocol.defaultBase, val model: String = "",
    val configured: Boolean = false, val active: Boolean = false, val vendor: AiVendor = AiVendor.native(protocol))
internal enum class AiIssue { CONFIGURATION, AUTHENTICATION, RATE_LIMIT, NETWORK, PROTOCOL, SOURCE, CHANGED, DISABLED, AUDIO, AUDIO_CONFIGURATION }
internal class AiFailure(val issue: AiIssue) : IOException(issue.name)

internal fun apiEndpoint(raw: String, protocol: AiProtocol): HttpUrl {
    val base = raw.trim().toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
    } ?: throw AiFailure(AiIssue.CONFIGURATION)
    val suffix = when (protocol) {
        AiProtocol.OPENAI -> listOf("chat", "completions")
        AiProtocol.ANTHROPIC -> listOf("messages")
    }
    val segments = base.pathSegments.dropLastWhile(String::isEmpty)
    if (segments.takeLast(suffix.size) == suffix) return base.newBuilder().encodedPath(base.encodedPath.trimEnd('/')).build()
    return base.newBuilder().encodedPath(base.encodedPath.trimEnd('/').ifEmpty { "/v1" }).apply {
        suffix.forEach { addPathSegment(it) }
    }.build()
}

internal fun JsonElement?.objectValue() = this as? JsonObject
internal fun JsonElement?.objects() = (this as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun candidateIndex(reply: String, count: Int): Int? {
    val value = reply.trim()
    if (value == "NONE") return null
    return Regex("C([1-9][0-9]?)").matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()
        ?.takeIf { it in 1..count }?.minus(1) ?: throw AiFailure(AiIssue.PROTOCOL)
}
