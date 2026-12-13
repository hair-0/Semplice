package app.semplice.player.ai

import android.util.Base64
import java.io.File
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

internal enum class SpeechService(val title: String, val url: String, val presets: List<String>) {
    OPENAI("OpenAI", "https://api.openai.com/v1/audio/transcriptions",
        listOf("whisper-1", "gpt-transcribe", "gpt-4o-transcribe", "gpt-4o-mini-transcribe")),
    QWEN("Qwen ASR", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", listOf("qwen3-asr-flash")),
    SILICONFLOW("SiliconFlow", "https://api.siliconflow.cn/v1/audio/transcriptions", listOf("FunAudioLLM/SenseVoiceSmall")),
    GROQ("Groq", "https://api.groq.com/openai/v1/audio/transcriptions", listOf("whisper-large-v3-turbo", "whisper-large-v3")),
    CUSTOM("OpenAI-compatible", "", listOf("whisper-1"));

    val defaultModel get() = presets.first()
    fun resolve(input: String): String {
        val base = input.trim().trimEnd('/').toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isBlank() && it.password.isBlank() && it.query == null && it.fragment == null
        } ?: throw AiFailure(AiIssue.CONFIGURATION)
        if (this == CUSTOM) {
            val path = base.encodedPath.removeSuffix("/chat/completions").trimEnd('/').ifBlank { "/v1" }
            return base.newBuilder().encodedPath(if (path.endsWith("/audio/transcriptions")) path else "$path/audio/transcriptions").build().toString()
        }
        if (base.toString() != url) throw AiFailure(AiIssue.CONFIGURATION)
        return url
    }
}
internal data class SpeechConfig(val service: SpeechService, val endpoint: String, val model: String, val saved: Boolean) {
    val identity get() = endpoint + "#" + model
    val destination get() = endpoint.toHttpUrlOrNull()?.host.orEmpty() + " · " + model
}
internal val AiProfile.audioDestination: String get() = base + "#" + model

internal fun speechRequest(profile: AiProfile, file: File, ext: String, mime: String, hint: String = ""): Request {
    val type = profile.speech ?: SpeechService.OPENAI
    val url = type.resolve(profile.base)
    val body = if (type == SpeechService.QWEN) {
        val data = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        buildJsonObject {
            put("model", profile.model)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "input_audio")
                            putJsonObject("input_audio") { put("data", "data:$mime;base64,$data") }
                        }
                    }
                }
            }
        }.toString().toRequestBody("application/json".toMediaType())
    } else {
        MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            addFormDataPart("model", profile.model)
            if (hint.isNotBlank() && type in setOf(SpeechService.OPENAI, SpeechService.GROQ, SpeechService.CUSTOM))
                addFormDataPart("prompt", hint)
            if (type == SpeechService.GROQ || type == SpeechService.OPENAI && profile.model == "whisper-1") {
                addFormDataPart("response_format", "verbose_json")
                addFormDataPart("timestamp_granularities[]", "segment")
                addFormDataPart("timestamp_granularities[]", "word")
            }
            addFormDataPart("file", "audio.$ext", file.asRequestBody(mime.toMediaType()))
        }.build()
    }
    return Request.Builder().url(url).header("Authorization", "Bearer ${profile.key}").post(body).build()
}
