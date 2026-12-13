package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricWord
import app.semplice.player.playback.shifted
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class Speech017Test {
    @Test fun officialEndpointsRejectOverridesAndCustomUrlsAreCanonicalized() {
        for (service in SpeechService.entries.filterNot { it == SpeechService.CUSTOM }) {
            assertEquals(service.url, service.resolve(service.url))
            assertThrows(AiFailure::class.java) { service.resolve("https://elsewhere.invalid/v1") }
        }
        val endpoint = "https://audio.example.invalid/api/v2/audio/transcriptions"
        for (base in listOf("https://audio.example.invalid/api/v2/", "https://audio.example.invalid/api/v2/chat/completions", endpoint))
            assertEquals(endpoint, SpeechService.CUSTOM.resolve(base))
        assertEquals("https://audio.example.invalid/v1/audio/transcriptions", SpeechService.CUSTOM.resolve("https://audio.example.invalid"))
        for (invalid in listOf("http://audio.example.invalid", "https://abc@audio.example.invalid/v1",
            "https://audio.example.invalid/v1?key=test", "https://audio.example.invalid/v1#tag", ""))
            assertThrows(AiFailure::class.java) { SpeechService.CUSTOM.resolve(invalid) }
    }

    @Test fun multipartOnlyAsksModelsThatSupportTimestampsAndKeepsNamesPrivate() {
        val audio = File.createTempFile("private-song", ".wav")
        try {
            audio.writeBytes(waveHeader(8) + ByteArray(8))
            for (service in listOf(SpeechService.OPENAI, SpeechService.GROQ, SpeechService.SILICONFLOW, SpeechService.CUSTOM)) {
                val endpoint = service.url.ifBlank { "https://audio.example.invalid/v1/audio/transcriptions" }
                for (name in service.presets) {
                    val profile = AiProfile(AiProtocol.OPENAI, endpoint, name, "fixture-token", speech = service)
                    val request = speechRequest(profile, audio, "wav", "audio/wav")
                    assertEquals(endpoint, request.url.toString())
                    assertEquals("Bearer fixture-token", request.header("Authorization"))
                    val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertTrue(body.contains("filename=\"audio.wav\"") && body.contains(name))
                    assertFalse(body.contains(audio.name) || body.contains(profile.key))
                    val timed = service == SpeechService.GROQ || service == SpeechService.OPENAI && name == "whisper-1"
                    assertEquals(timed, body.contains("verbose_json"))
                    assertEquals(timed, body.contains("timestamp_granularities[]"))
                }
            }
        } finally { audio.delete() }
    }

    @Test fun qwenAndSenseVoiceReturnStaticLyricsWithoutFakeCues() {
        val expected = listOf(LyricLine(null, "甲"), LyricLine(null, "乙"))
        assertEquals(expected, transcriptionLyrics("""{"choices":[{"message":{"role":"assistant","content":"甲\n乙"}}]}"""))
        assertEquals(expected, transcriptionLyrics("""{"text":"甲\n乙"}"""))
        for (bad in listOf("""{"choices":[]}""", """{"choices":[{"message":{"content":null}}]}""", """{"error":"invalid"}"""))
            assertThrows(AiFailure::class.java) { transcriptionLyrics(bad) }
    }

    @Test fun realWordCuesMatchEachOccurrenceAndMoveWithTheirAudioChunk() {
        val reply = """{"segments":[{"start":0.5,"end":2,"text":"Go go!"}],"words":[
            {"start":0.5,"end":1,"word":"Go"},{"start":1,"end":1.9,"word":" go"},
            {"start":3,"end":4,"word":"outside"}]}"""
        val shifted = transcriptionLyrics(reply).single().shifted(120000)
        assertEquals(120500L, shifted.timeMs)
        assertEquals(122000L, shifted.endMs)
        assertEquals(listOf(LyricWord(120500, 121000, 0, 2), LyricWord(121000, 121900, 3, 5)), shifted.words)
    }

    @Test fun uncertainCuesKeepTheirTextAndOverlappingWordsDoNotDropTheSong() {
        val lines = transcriptionLyrics("""{"segments":[{"text":"intro"},{"start":2,"end":3,"text":"a b"}],
          "words":[{"start":2,"end":2.6,"word":"a"},{"start":2.5,"end":3.5,"word":"b"}]}""")
        assertEquals(LyricLine(null, "intro"), lines.first())
        assertEquals(listOf(LyricWord(2000, 2500, 0, 1), LyricWord(2500, 3000, 2, 3)), lines.last().words)
    }

    @Test fun eachChunkHasAStandaloneMono16kHzWaveHeader() {
        val bytes = 120 * 32000
        val data = waveHeader(bytes)
        assertEquals(44, data.size)
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(data, 0, 4))
        assertEquals(bytes + 36, header.getInt(4))
        assertEquals("WAVEfmt ", String(data, 8, 8))
        assertEquals(1, header.getShort(20).toInt())
        assertEquals(1, header.getShort(22).toInt())
        assertEquals(16000, header.getInt(24))
        assertEquals(32000, header.getInt(28))
        assertEquals(16, header.getShort(34).toInt())
        assertEquals("data", String(data, 36, 4))
        assertEquals(bytes, header.getInt(40))
    }
}
