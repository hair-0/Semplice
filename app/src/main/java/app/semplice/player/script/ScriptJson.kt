package app.semplice.player.script

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Count containers iteratively before the host builds or traverses a JSON tree.
 * Do not count brackets in lyric text, URLs or escaped quotes. The parser
 * remains responsible for JSON syntax and type checking.
 */
internal fun String.checkScriptNesting(): String {
    var depth = 0
    var quoted = false
    var escaped = false
    for (ch in this) {
        if (quoted) {
            if (escaped) escaped = false
            else if (ch == '\\') escaped = true
            else if (ch == '"') quoted = false
        } else when (ch) {
            '"' -> quoted = true
            '{', '[' -> require(++depth <= 64) { "invalid" }
            '}', ']' -> require(--depth >= 0) { "invalid" }
        }
    }
    require(!quoted && depth == 0) { "invalid" }
    return this
}

internal fun parseScriptJson(text: String): JsonElement = Json.parseToJsonElement(text.checkScriptNesting())
