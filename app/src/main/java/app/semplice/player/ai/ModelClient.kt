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
