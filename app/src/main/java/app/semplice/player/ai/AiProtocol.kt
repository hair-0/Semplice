package app.semplice.player.ai

import app.semplice.player.plugins.consume
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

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
private val jsonType = "application/json; charset=utf-8".toMediaType()

internal interface AiAdapter {
    val protocol: AiProtocol
    fun request(profile: AiProfile, system: String, prompt: String, outputBudget: Int = 128): Request
    fun parse(json: JsonObject): String
}

private object OpenAiAdapter : AiAdapter {
    override val protocol = AiProtocol.OPENAI
    override fun request(profile: AiProfile, system: String, prompt: String, outputBudget: Int): Request {
        val json = buildJsonObject {
            put("model", profile.model)
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", prompt) })
            }
        }
        return Request.Builder().url(apiEndpoint(profile.base, protocol))
            .header("Authorization", "Bearer ${profile.key}").post(json.toString().toRequestBody(jsonType)).build()
    }
    override fun parse(json: JsonObject): String = json["choices"].objects().firstOrNull()?.get("message")
        .objectValue()?.let { message ->
            message.text("content").ifBlank { message["content"].objects().joinToString("") { it.text("text") } }
        }.orEmpty()
}

private object AnthropicAdapter : AiAdapter {
    override val protocol = AiProtocol.ANTHROPIC
    override fun request(profile: AiProfile, system: String, prompt: String, outputBudget: Int): Request {
        val json = buildJsonObject {
            put("model", profile.model)
            put("system", system)
            put("max_tokens", outputBudget)
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "user"); put("content", prompt) })
            }
        }
        return Request.Builder().url(apiEndpoint(profile.base, protocol))
            .header("x-api-key", profile.key).header("anthropic-version", "2023-06-01")
            .post(json.toString().toRequestBody(jsonType)).build()
    }
    override fun parse(json: JsonObject): String = json["content"].objects()
        .filter { it.text("type") == "text" }.joinToString("") { it.text("text") }
}

internal fun aiAdapter(protocol: AiProtocol): AiAdapter = when (protocol) {
    AiProtocol.OPENAI -> OpenAiAdapter
    AiProtocol.ANTHROPIC -> AnthropicAdapter
}

internal fun candidateIndex(reply: String, count: Int): Int? {
    val value = reply.trim()
    if (value == "NONE") return null
    return Regex("C([1-9][0-9]?)").matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()
        ?.takeIf { it in 1..count }?.minus(1) ?: throw AiFailure(AiIssue.PROTOCOL)
}

internal class ModelClient(client: OkHttpClient = OkHttpClient(), private val meter: UsageMeter? = null) {
    // Model credentials are only ever sent to the address the user selected.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(45, TimeUnit.SECONDS).build()

    suspend fun answer(profile: AiProfile, system: String, prompt: String, outputBudget: Int = 128, task: String = "TEST"): String {
        if (profile.key.isBlank()) throw AiFailure(AiIssue.CONFIGURATION)
        val adapter = aiAdapter(profile.protocol)
        return meter.track(task, profile) { capture ->
            val json = requestJson(adapter.request(profile, system, prompt, outputBudget))
            capture(json)
            adapter.parse(json).takeIf { it.isNotBlank() } ?: throw AiFailure(AiIssue.PROTOCOL)
        }
    }

    suspend fun searchRecording(profile: AiProfile, input: String, prompts: PromptSnapshot = PromptSnapshot(emptyMap())): Pair<String, String>? {
        if (profile.key.isBlank()) throw AiFailure(AiIssue.CONFIGURATION)
        val instruction = prompts.text(PromptKind.SEARCH)
        val endpoint = apiEndpoint(profile.base, profile.protocol)
        val reply = when {
            profile.vendor == AiVendor.OPENAI && endpoint == apiEndpoint(AiVendor.OPENAI.endpoint, AiProtocol.OPENAI) -> {
                val body = buildJsonObject {
                    put("model", profile.model); put("instructions", instruction); put("input", input)
                    putJsonArray("tools") { add(buildJsonObject { put("type", "web_search") }) }
                }
                val result = searchJson(profile, Request.Builder().url("https://api.openai.com/v1/responses")
                    .header("Authorization", "Bearer ${profile.key}").post(body.toString().toRequestBody(jsonType)).build())
                result["output"].objects().flatMap { it["content"].objects() }.joinToString("") { it.text("text") }
            }
            profile.vendor == AiVendor.ANTHROPIC && endpoint == apiEndpoint(AiVendor.ANTHROPIC.endpoint, AiProtocol.ANTHROPIC) -> {
                val body = buildJsonObject {
                    put("model", profile.model); put("max_tokens", 600); put("system", instruction)
                    putJsonArray("tools") { add(buildJsonObject { put("type", "web_search_20250305"); put("name", "web_search"); put("max_uses", 2) }) }
                    putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", input) }) }
                }
                val result = searchJson(profile, Request.Builder().url(endpoint).header("x-api-key", profile.key)
                    .header("anthropic-version", "2023-06-01").post(body.toString().toRequestBody(jsonType)).build())
                result["content"].objects().filter { it.text("type") == "text" }.joinToString("") { it.text("text") }
            }
            else -> answer(profile, prompts.text(PromptKind.QUERY), input, 400, "QUERY")
        }
        val row = runCatching { Json.parseToJsonElement(reply.substringAfter('{', "").let { "{" + it.substringBeforeLast('}') + "}" }).objectValue() }.getOrNull()
        return row?.text("title")?.takeIf { it.isNotBlank() && it.length <= 250 }?.let { it to row.text("artist").take(250) }
    }

    private suspend fun searchJson(profile: AiProfile, request: Request): JsonObject =
        meter.track("SEARCH", profile) { capture -> requestJson(request).also(capture) }

    private suspend fun requestJson(request: Request): JsonObject {
        try {
            return http.consume(request) { response ->
                when (response.code) {
                    401, 403 -> throw AiFailure(AiIssue.AUTHENTICATION)
                    429 -> throw AiFailure(AiIssue.RATE_LIMIT)
                    in 200..299 -> Unit
                    else -> throw AiFailure(AiIssue.NETWORK)
                }
                val source = response.body.source()
                if (source.request(1_048_577L)) throw AiFailure(AiIssue.PROTOCOL)
                val json = runCatching { Json.parseToJsonElement(source.readUtf8()).objectValue() }.getOrNull()
                    ?: throw AiFailure(AiIssue.PROTOCOL)
                json
            }
        } catch (e: AiFailure) {
            throw e
        } catch (_: IOException) {
            throw AiFailure(AiIssue.NETWORK)
        }
    }
}
