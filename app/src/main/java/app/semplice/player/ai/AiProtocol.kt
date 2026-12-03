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
internal data class AiProfile(val protocol: AiProtocol, val base: String, val model: String, val key: String) {
    override fun toString() = "AiProfile(protocol=$protocol, configured=true)"
}
internal data class AiProfileInfo(val protocol: AiProtocol, val base: String = protocol.defaultBase, val model: String = "",
    val configured: Boolean = false, val active: Boolean = false)
internal enum class AiIssue { CONFIGURATION, AUTHENTICATION, RATE_LIMIT, NETWORK, PROTOCOL, SOURCE, CHANGED }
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
    fun request(profile: AiProfile, system: String, prompt: String): Request
    fun parse(json: JsonObject): String
}

private object OpenAiAdapter : AiAdapter {
    override val protocol = AiProtocol.OPENAI
    override fun request(profile: AiProfile, system: String, prompt: String): Request {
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
    override fun request(profile: AiProfile, system: String, prompt: String): Request {
        val json = buildJsonObject {
            put("model", profile.model)
            put("system", system)
            put("max_tokens", 128)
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

internal class ModelClient(client: OkHttpClient = OkHttpClient()) {
    // Model credentials are only ever sent to the address the user selected.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(45, TimeUnit.SECONDS).build()

    suspend fun answer(profile: AiProfile, system: String, prompt: String): String {
        val adapter = aiAdapter(profile.protocol)
        try {
            return http.consume(adapter.request(profile, system, prompt)) { response ->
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
                adapter.parse(json).takeIf { it.isNotBlank() } ?: throw AiFailure(AiIssue.PROTOCOL)
            }
        } catch (e: AiFailure) {
            throw e
        } catch (_: IOException) {
            throw AiFailure(AiIssue.NETWORK)
        }
    }
}
