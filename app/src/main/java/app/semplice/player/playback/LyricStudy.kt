package app.semplice.player.playback

import android.content.SharedPreferences
import app.semplice.player.ai.AiLibraryTools
import app.semplice.player.ai.PromptKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class StudyLine(
    val source: String, val kana: String? = null, val roman: String? = null, val starred: Boolean = false,
    val at: Long? = null, val end: Long? = null, val cues: List<LyricWord> = emptyList()
)

internal data class StudyDisplay(
    val lead: Boolean = true, val translated: Boolean = true, val kana: Boolean = false,
    val roman: Boolean = false, val back: Boolean = true, val percent: Int = 75
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit().putBoolean("lead",lead).putBoolean("translated",translated).putBoolean("kana",kana)
            .putBoolean("roman",roman).putBoolean("back",back).putInt("percent",percent).apply()
    }
    companion object {
        fun load(prefs: SharedPreferences) = StudyDisplay(prefs.getBoolean("lead",true),prefs.getBoolean("translated",true),
            prefs.getBoolean("kana",false),prefs.getBoolean("roman",false),prefs.getBoolean("back",true),prefs.getInt("percent",75))
    }
}

internal fun lineEnd(lines: List<LyricLine>, index: Int, duration: Long): Long? {
    val line = lines[index]
    val start = line.timeMs ?: return null
    return listOfNotNull(line.endMs, lines.getOrNull(index+1)?.timeMs,duration.takeIf { it > 0L }).filter { it > start }.minOrNull()
}

internal fun mergeStudy(lines: List<LyricLine>, saved: Map<Int,StudyLine>): List<LyricLine> {
    if (saved.isEmpty()) return lines
    return lines.mapIndexed { i,line ->
        val item = saved[i]?.takeIf { it.source == line.text } ?: return@mapIndexed line
        val cues = item.cues.takeIf { line.words.isEmpty() && item.at == line.timeMs && it.isNotEmpty() &&
            (line.endMs == null || item.end == line.endMs) && (lines.getOrNull(i+1)?.timeMs ?: Long.MAX_VALUE) >= (item.end ?: 0) &&
            VocalLayer(line.text,item.at,item.end,it).valid() }.orEmpty()
        val old = line.vocals ?: Vocals()
        line.copy(words = cues.ifEmpty { line.words }, vocals=old.copy(
            kana = old.kana ?: item.kana?.let { VocalLayer(it) },
            roman = old.roman ?: item.roman?.let { VocalLayer(it) }))
    }
}

internal fun estimatedWords(parts: JsonArray, line: LyricLine, end: Long): List<LyricWord> {
    val base = requireNotNull(line.timeMs)
    require(end > base && parts.size in 1..line.text.length)
    val starts = parts.map { it.jsonObject.getValue("startMs").jsonPrimitive.long }
    require(starts.first() == 0L && starts.last() < end-base && starts.zipWithNext().all { it.first < it.second })
    var offset = 0
    return parts.mapIndexed { i,p ->
        val text = p.jsonObject.getValue("text").jsonPrimitive.content
        require(text.isNotEmpty() && line.text.startsWith(text, offset) && !text.first().isLowSurrogate() && !text.last().isHighSurrogate())
        val start = offset
        offset += text.length
        LyricWord(base + starts[i], starts.getOrNull(i+1)?.plus(base) ?: end, start, offset)
    }.also { check(offset == line.text.length) }
}

internal suspend fun queryStudy(ai: AiLibraryTools, kind: PromptKind, lines: List<LyricLine>, indices: List<Int>,
    duration: Long, existing: Map<Int,StudyLine>): Map<Int,StudyLine> {
    val result = mutableMapOf<Int,StudyLine>()
    require(indices.isNotEmpty() && indices.size <= 8)
    for (batch in indices.chunked(if (kind == PromptKind.WORD_TIMING) 2 else 6)) {
        val prompt = buildJsonArray {
            for (index in batch) addJsonObject {
                val line = lines[index]
                put("id",index)
                put("text",line.text)
                if (kind == PromptKind.WORD_TIMING) put("durationMs",requireNotNull(lineEnd(lines,index,duration))-requireNotNull(line.timeMs))
            }
        }
        val raw = ai.assist(kind.name,kind.render(null),prompt.toString(),4096)
        fun prior(i: Int) = existing[i]?.takeIf { it.source == lines[i].text } ?: StudyLine(lines[i].text)
        if (kind == PromptKind.READING) {
            for ((i,v) in parseReadings(raw,batch.toSet())) result[i] = prior(i).copy(kana=v.kana, roman=v.roman)
        } else {
            val json = Json.parseToJsonElement(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
            for (entry in json.jsonObject.getValue("lines").jsonArray) {
                val i = entry.jsonObject.getValue("id").jsonPrimitive.int
                require(i in batch && i !in result)
                val end = requireNotNull(lineEnd(lines,i,duration))
                val words = estimatedWords(entry.jsonObject.getValue("parts").jsonArray,lines[i],end)
                result[i] = prior(i).copy(at=lines[i].timeMs,end=end,cues=words)
            }
        }
    }
    require(result.keys == indices.toSet())
    return result
}

internal fun storedStudy(prefs: SharedPreferences, id: String): Map<Int,StudyLine> =
    runCatching { Json.decodeFromString<Map<Int,StudyLine>>(prefs.getString("lines:"+id,"{}") ?: "{}") }.getOrDefault(emptyMap())

internal fun saveStudy(prefs: SharedPreferences,id: String, lines: Map<Int,StudyLine>): Boolean {
    val json = Json.encodeToString(lines)
    if (json.length > 1024*1024) return false
    if (lines.isEmpty()) prefs.edit().remove("lines:"+id).apply() else prefs.edit().putString("lines:"+id,json).apply()
    return true
}
