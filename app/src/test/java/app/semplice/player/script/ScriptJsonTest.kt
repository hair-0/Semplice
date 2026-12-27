package app.semplice.player.script

import java.nio.charset.CharacterCodingException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ScriptJsonTest {
    @Test fun countsContainersWithoutCountingLyricsOrEscapedQuotes() {
        val content = buildJsonObject {
            put("text", "[01:23.45] \"{[".repeat(150) + "\\\\\"}}]" + "\\")
            put("empty", "{}")
        }
        assertEquals(content, parseScriptJson(content.toString()))
        assertEquals(JsonPrimitive("[]"), parseScriptJson("\"[]\""))
        val boundary = "[".repeat(63) + content + "]".repeat(63)
        assertEquals(boundary, parseScriptJson(boundary).toString())
        assertThrows(IllegalArgumentException::class.java) { parseScriptJson("[$boundary]") }
        for (invalid in listOf("}", "{\"unfinished\":", "[\"quote]", "[}", "[".repeat(20_000))) {
            assertThrows(IllegalArgumentException::class.java) { parseScriptJson(invalid) }
        }
    }

    @Test fun damagedProviderTextNeverBecomesAReplacementCharacterInEditedTags() {
        val malformed = """{"title":"""".encodeToByteArray() + byteArrayOf(0xc2.toByte()) + "\"}".encodeToByteArray()
        val encoding = assertThrows(CharacterCodingException::class.java) { catalogText(malformed) }
        assertEquals("invalid", catalogError(encoding))
        val nested = assertThrows(IllegalArgumentException::class.java) { catalogText("[".repeat(80).encodeToByteArray()) }
        assertEquals("invalid", catalogError(nested))
        val text = "\uFEFF{\"title\":\"歌 🎧\"}"
        assertEquals(text, catalogText(text.encodeToByteArray()))
    }
}
