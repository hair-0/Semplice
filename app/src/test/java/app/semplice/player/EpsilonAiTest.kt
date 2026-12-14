package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.data.*
import app.semplice.player.library.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import app.semplice.player.playback.LyricLine
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class EpsilonAiTest {
    @Test fun migrateRetiredPromptSettingsWithoutResettingOtherOptions() {
        val previous = mapOf("GLOSS" to "word", "READING" to "vocal", "WORD_TIMING" to "align")
        val current = previous.currentTaskSettings()
        assertEquals(mapOf("WORD_TIMING" to "align"), current)
        assertTrue(validPrompts(current))
        assertFalse(validPrompts((previous + ("UNKNOWN" to "bad")).currentTaskSettings()))
        val oldRates = AiPreferences(budget = 12.0, days = 19,
            assignments = previous.keys.associateWith { AiVendor.QWEN })
        val settings = oldRates.currentTasks()
        settings.validate()
        assertEquals(oldRates.copy(assignments = mapOf("WORD_TIMING" to AiVendor.QWEN)), settings)
        assertEquals(settings, settings.currentTasks())
    }

    @Test fun requireCompleteOrderedWordTimings() {
        val row = LyricLine(1000,"あさ")
        val parts = """[{"text":"あ","startMs":0},{"text":"さ","startMs":550}]"""
        fun verify(s: String) = estimatedWords(Json.parseToJsonElement(s).jsonArray,row,2000)
        assertEquals(1550L,verify(parts).last().startMs)
        assertThrows(IllegalArgumentException::class.java) { verify(parts.replace("さ","き")) }
        assertThrows(IllegalArgumentException::class.java) { verify(parts.replace("550","1000")) }
    }

    @Test fun billingUnknownIsDifferentFromZeroAndAudioIsPricedByMinute() {
        val unknown = parseConsumption(null)
        assertNull(unknown.input)
        assertNull(unknown.estimate(AiRate(1.0, 2.0), 0))
        assertNull(Consumption(1, 1, 0).estimate(AiRate(output = 1.0), 0))
        assertEquals(3.0, unknown.estimate(AiRate(audioMinute = 2.0), 90000)!!, 0.00001)
        assertEquals(0.0, Consumption(0, 0, null).estimate(AiRate(1.0, 2.0), 0)!!, 0.00001)
    }

    @Test fun cacheUseIsNotDoubleCountedAcrossProtocols() {
        fun usage(body: String) = parseConsumption(Json.parseToJsonElement("""{"usage":$body}""").jsonObject)
        val open = usage("""{"prompt_tokens":900,"completion_tokens":12,"prompt_tokens_details":{"cached_tokens":100}}""")
        val anthropic = usage("""{"input_tokens":750,"output_tokens":12,"cache_read_input_tokens":100,"cache_creation_input_tokens":50}""")
        assertEquals(Consumption(900, 12, 100), open)
        assertEquals(open, anthropic)
        assertEquals(0.001836, open.estimate(AiRate(2.0, 3.0), 0)!!, 0.0000001)
        assertNull(usage("""{"input_tokens":-1,"output_tokens":0}""").input)
        assertThrows(IllegalArgumentException::class.java) { AiPreferences(days = 0).validate() }
        assertThrows(IllegalArgumentException::class.java) { AiPreferences(budget = Double.NaN).validate() }
        assertThrows(IllegalArgumentException::class.java) { AiPreferences(rates = mapOf("m" to AiRate(input = -1.0))).validate() }
    }

    @Test fun undoPayloadsRoundTripAndFitCursorWindows() {
        val state = SavedEdit("content://clip", TrackTags("Before", "Artist", "Album"))
        val payload = UndoPayload(state, "After", null)
        assertEquals(payload, unpackChange(packChange(payload)))
        assertNotEquals(state.hash(), state.copy(uri = null).hash())
        val bytes = ByteArray(256000) { it.toByte() }
        val chunks = parts(5, bytes)
        assertTrue(chunks.all { it.bytes.size <= 81920 && it.seq == 5L })
        assertEquals(chunks.indices.toList(), chunks.map { it.part })
        val stream = java.io.ByteArrayOutputStream()
        chunks.forEach { stream.write(it.bytes) }
        assertArrayEquals(bytes, stream.toByteArray())
    }

    @Test fun playlistsOnlySupplyRelativeNamesForLocalMatching() {
        val entries = parseM3u("\uFEFF#EXTM3U\r\n#EXTINF:123.5,Artist - A\r\nC:\\Music\\track.m4a\n../B.flac\n")
        assertEquals(listOf("track.m4a", "B.flac"), entries.map { it.name })
        assertEquals("A", entries.first().tags.title)
        assertEquals("Artist", entries.first().tags.artist)
        assertEquals(123500L, entries.first().duration)
        val song = Track("a", "content://local", title = "A", artist = "Artist", durationMs = 123000)
        assertTrue(MatchIndex(listOf(song)).match(entries.first()) { error("No fingerprint") }.certain)
        assertFalse(MatchIndex(listOf(song.copy(durationMs = 120000))).match(entries.first()) { null }.certain)
        assertThrows(IllegalArgumentException::class.java) { parseM3u("#EXTM3U\n") }
    }

    @Test fun duplicateNamesOrMismatchingSamplesAlwaysRequireReview() {
        val track = Track("a", "content://local", title = "A", artist = "Artist", durationMs = 123000, size = 123)
        val other = track.copy(id = "b")
        val row = SongIdentity("legacy", track.tags(), 123000, "123:sha")
        val unique = MatchIndex(listOf(track, other)).match(row) { if (it.id == "b") "123:sha" else "123:no" }
        assertTrue(unique.certain)
        assertEquals("b", unique.candidates.single().id)
        assertFalse(MatchIndex(listOf(track, other)).match(row) { "123:sha" }.certain)
        assertFalse(MatchIndex(listOf(track)).match(row) { "123:other" }.certain)
        assertFalse(MatchIndex(listOf(track, other)).match(row.copy(fingerprint = null)) { null }.certain)
    }
}
