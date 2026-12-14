package app.semplice.player.ai

import app.semplice.player.playback.LyricExtra
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricWord
import app.semplice.player.playback.lineEnd
import kotlinx.serialization.json.*

internal fun estimatedWords(parts: JsonArray, line: LyricLine, end: Long): List<LyricWord> {
    val base = requireNotNull(line.timeMs)
    require(end > base && parts.size in 1..line.text.length)
    val starts = parts.map { it.jsonObject.getValue("startMs").jsonPrimitive.long }
    require(starts.first() == 0L && starts.last() < end - base && starts.zipWithNext().all { it.first < it.second })
    var offset = 0
    return parts.mapIndexed { i, p ->
        val part = p.jsonObject.getValue("text").jsonPrimitive
        val text = part.content
        require(part.isString && text.isNotEmpty() && line.text.startsWith(text, offset) &&
            !text.first().isLowSurrogate() && !text.last().isHighSurrogate())
        val start = offset
        offset += text.length
        LyricWord(base + starts[i], starts.getOrNull(i + 1)?.plus(base) ?: end, start, offset)
    }.also { require(offset == line.text.length) }
}

internal suspend fun estimateLineTimings(
    ai: AiLibraryTools, lines: List<LyricLine>, indices: List<Int>, duration: Long, existing: Map<Int, LyricExtra>,
): Map<Int, LyricExtra> {
    val result = mutableMapOf<Int, LyricExtra>()
    require(indices.size in 1..8 && indices.distinct().size == indices.size)
    val kind = PromptKind.WORD_TIMING
    for (batch in indices.chunked(2)) {
        val prompt = buildJsonArray {
            for (index in batch) addJsonObject {
                val line = lines[index]
                require(line.words.isEmpty())
                put("id", index)
                put("text", line.text)
                put("durationMs", requireNotNull(lineEnd(lines, index, duration)) - requireNotNull(line.timeMs))
            }
        }
        val raw = ai.assist(kind.name, kind.render(null), prompt.toString(), 4096)
        val json = Json.parseToJsonElement(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
        for (entry in json.jsonObject.getValue("lines").jsonArray) {
            val i = entry.jsonObject.getValue("id").jsonPrimitive.int
            require(i in batch && i !in result)
            val end = requireNotNull(lineEnd(lines, i, duration))
            val words = estimatedWords(entry.jsonObject.getValue("parts").jsonArray, lines[i], end)
            val prior = existing[i]?.takeIf { it.source == lines[i].text } ?: LyricExtra(lines[i].text)
            result[i] = prior.copy(at = lines[i].timeMs, end = end, cues = words)
        }
        require(result.keys.containsAll(batch))
    }
    return result
}
