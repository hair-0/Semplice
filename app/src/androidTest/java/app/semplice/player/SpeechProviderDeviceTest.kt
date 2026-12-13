package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.ai.*
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricLine
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechProviderDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun selectingSpeechServiceNeverRepurposesKeysOrPreviousConsent() = runBlocking(Dispatchers.IO) {
        val vaultName = "speech-test-" + UUID.randomUUID()
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String?, mode: Int) = app.getSharedPreferences(vaultName, mode)
        }
        val vault = AiProfiles(context)
        val audio = File.createTempFile("private-track", ".wav", context.cacheDir)
        try {
            audio.writeBytes(waveHeader(32000) + ByteArray(32000))
            val track = Track("speech-fixture", Uri.fromFile(audio).toString(), title = "Never send this title")
            vault.setEnabled(true)
            vault.save(vault.draft(AiVendor.CUSTOM_OPENAI, "https://text.example.invalid/v1", "chat", "text-key"))
            assertNull(vault.audioProfile())
            vault.save(vault.draft(AiVendor.OPENAI, AiVendor.OPENAI.endpoint, "chat", "existing-openai-key"))
            assertEquals("whisper-1", vault.audioProfile()?.model)
            var last = vault.audioInfo().identity
            for (service in listOf(SpeechService.QWEN, SpeechService.GROQ, SpeechService.SILICONFLOW, SpeechService.CUSTOM)) {
                val url = service.url.ifBlank { "https://speech.example.invalid/v1/audio/transcriptions" }
                val token = "fixture-" + service.name
                val config = vault.draftAudio(service, url, service.defaultModel, token)
                vault.saveAudio(config)
                val speech = vault.audioInfo()
                assertEquals(service, speech.service)
                assertEquals(url, speech.endpoint)
                assertEquals("existing-openai-key", vault.active()?.key)
                val calls = mutableListOf<String>()
                val http = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    calls.add(request.url.toString())
                    assertEquals("Bearer $token", request.header("Authorization"))
                    val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertFalse(body.contains(track.title) || body.contains(audio.name))
                    val reply = if (service == SpeechService.QWEN) {
                        val content = JSONObject(body).getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0)
                        val data = content.getJSONObject("input_audio").getString("data")
                        assertEquals("input_audio", content.getString("type"))
                        assertTrue(data.startsWith("data:audio/wav;base64,"))
                        assertArrayEquals(audio.readBytes(), Base64.decode(data.substringAfter(','), Base64.NO_WRAP))
                        """{"choices":[{"message":{"content":"test"}}]}"""
                    } else {
                        assertTrue(body.contains("filename=\"audio.wav\"") && body.contains(service.defaultModel))
                        """{"text":"test"}"""
                    }
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(reply.toResponseBody("application/json".toMediaType())).build()
                }.build()
                val tools = AiLibraryTools(vault, transcription = AudioTranscriptionSkill(http))
                val stale = runCatching { tools.transcribe(context, track, last) }.exceptionOrNull() as AiFailure
                assertEquals(AiIssue.AUDIO_CONFIGURATION, stale.issue)
                assertTrue(calls.isEmpty())
                assertEquals(listOf(LyricLine(null, "test")), tools.transcribe(context, track, speech.identity))
                assertEquals(listOf(url), calls)
                last = speech.identity
                assertFalse(context.getSharedPreferences(vaultName, 0).all.toString().contains(token))
            }
            val changedBase = runCatching {
                vault.draftAudio(SpeechService.CUSTOM, "https://another.example.invalid/v1", "whisper-1", "")
            }.exceptionOrNull() as AiFailure
            assertEquals(AiIssue.CONFIGURATION, changedBase.issue)
            vault.clearAudio(SpeechService.CUSTOM)
            assertNull(vault.audioProfile())
            assertFalse(vault.audioInfo().saved)
        } finally {
            audio.delete()
            app.deleteSharedPreferences(vaultName)
        }
        Unit
    }
}
