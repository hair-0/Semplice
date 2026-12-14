package app.semplice.player

import app.semplice.player.ai.*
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
}
