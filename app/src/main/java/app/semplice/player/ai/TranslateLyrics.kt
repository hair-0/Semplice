package app.semplice.player.ai

import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.SongLanguages
import app.semplice.player.playback.SongTextMode
import app.semplice.player.playback.TextLanguage
import app.semplice.player.playback.isSource
import app.semplice.player.playback.sourceLyricsTag
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val AiProfileInfo.translationDestination: String get() = apiEndpoint(base, protocol).toString() + " · " + model
private val AiProfile.translationDestination: String get() = apiEndpoint(base, protocol).toString() + " · " + model

@Serializable
internal data class TranslationLine(val id: Int, val text: String)

internal fun readTranslation(reply: String, expected: List<TranslationLine>): Map<Int, String> {
    val clean = reply.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val result = runCatching { Json.decodeFromString<List<TranslationLine>>(clean) }.getOrNull()
        ?: throw AiFailure(AiIssue.PROTOCOL)
    if (result.size != expected.size || result.map { it.id }.toSet() != expected.map { it.id }.toSet() ||
        result.any { it.text.isBlank() || it.text.length > 4000 || '\u0000' in it.text })
        throw AiFailure(AiIssue.PROTOCOL)
    return result.associate { it.id to it.text.trim() }
}

/** The endpoint and model displayed to the listener must be the ones receiving the text. */
internal suspend fun AiLibraryTools.translateMissing(lines: List<TranslationLine>, target: String, destination: String): Map<Int, String> =
    enabledCall {
        val result = mutableMapOf<Int, String>()
        var first = 0
        while (first < lines.size) {
            var end = first
            var chars = 0
            while (end < lines.size && (lines[end].id == -1) == (lines[first].id == -1) && end - first < 28 && chars + lines[end].text.length <= 5500) {
                chars += lines[end++].text.length
            }
            if (first == end) throw AiFailure(AiIssue.SOURCE)
            val chunk = lines.subList(first, end)
            // The user can switch providers while a long song is still translating.
            val profile = profiles.active()?.takeIf { it.translationDestination == destination }
                ?: throw AiFailure(AiIssue.CONFIGURATION)
            val reply = translateBatch(profile, target, Json.encodeToString(chunk), isTitle = chunk.first().id == -1)
            result.putAll(readTranslation(reply, chunk))
            first = end
        }
        result
    }

/** Resolve local text first. AI results stay in the review draft until the workflow commits. */
internal suspend fun AiLibraryTools.translateForBatch(
    languages: SongLanguages, id: String, title: String, lines: List<LyricLine>,
    target: TextLanguage, destination: String?, published: List<String>? = null,
    includeTitle: Boolean = true, useExistingOnly: Boolean = false,
): List<String> {
    require(target != TextLanguage.ORIGINAL)
    val hasTitle = languages.available(id, title, target)
    val previous = if (isSource(target, sourceLyricsTag(lines))) {
        // Match the single-song panel. Do not send a native lyric to the model merely
        // because the title still needs translation.
        languages.sheet(id, title, LyricSheet(lines), SongTextMode(target), rememberSource = false).lines.map { it.text }
    } else languages.equivalents(id, title, lines, target, rememberAlignment = false)
        .mapIndexed { index, text -> text.ifBlank { published?.getOrNull(index).orEmpty() } }
    val missing = buildList {
        if (includeTitle && !hasTitle && title.isNotBlank()) add(TranslationLine(-1, title))
        lines.forEachIndexed { index, line ->
            if (line.text.isNotBlank() && previous[index].isBlank()) add(TranslationLine(index, line.text))
        }
    }
    val additions = if (missing.isEmpty() || useExistingOnly) emptyMap() else {
        if (destination == null) throw AiFailure(AiIssue.CONFIGURATION)
        translateMissing(missing, target.modelName, destination)
    }
    val name = additions[-1] ?: languages.title(id, title, SongTextMode(target))
    return listOf(name) + previous.mapIndexed { i, value -> additions[i] ?: value }
}
