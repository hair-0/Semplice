package app.semplice.player.plugins

import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.hasHan
import app.semplice.player.playback.hasKana
import app.semplice.player.playback.parseLyrics
import java.text.Normalizer
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

internal data class PublishedTranslation(
    val source: LyricSource,
    val remoteId: String,
    val lines: List<String>,
    val verified: Boolean,
    val references: Map<String, LyricSource> = mapOf((source.name + "/" + remoteId) to source),
)

internal data class PublishedResult(
    val candidates: List<PublishedTranslation> = emptyList(),
    val unavailable: Boolean = false,
    val disabled: Boolean = false,
) {
    /** Combine complementary matches only for empty rows. Manual review always shows each edition separately. */
    fun verifiedFill(existing: List<String>): PublishedTranslation? {
        val eligible = candidates.filter { it.verified && it.lines.size == existing.size }
        val references = linkedMapOf<String, LyricSource>()
        val lines = existing.mapIndexed { i, current ->
            if (current.isNotBlank()) return@mapIndexed ""
            val choice = eligible.firstOrNull { it.lines[i].isNotBlank() } ?: return@mapIndexed ""
            references.putAll(choice.references)
            choice.lines[i]
        }
        if (references.isEmpty()) return null
        return eligible.first().copy(lines = lines, references = references)
    }
}

private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().filter(Char::isLetterOrDigit)
private fun String.chineseLine() = isNotBlank() && hasHan() && !hasKana() && !contains("纯音乐") && !contains("暂无翻译")

/** QQ Music sends translations as a separate LRC. No positional guessing when a time is missing. */
internal fun attachTranslatedRows(original: List<LyricLine>, chinese: List<LyricLine>): List<LyricLine> {
    val timed = chinese.filter { it.timeMs != null }.associateBy { it.timeMs }
    val plain = original.size == chinese.size && original.all { it.timeMs == null } && chinese.all { it.timeMs == null }
    return original.mapIndexed { index, line ->
        val other = if (plain) chinese[index] else timed[line.timeMs]
        val translated = other?.text?.takeIf { it.chineseLine() && it != line.text }
        if (translated == null || !line.translation.isNullOrBlank()) line else line.copy(translation = translated)
    }
}

/** Keep the local clock and all its word cues. Match original text monotonically, including repeated refrains. */
internal fun alignPublished(original: List<LyricLine>, incoming: List<LyricLine>): List<String> {
    val positions = mutableMapOf<String, ArrayDeque<Int>>()
    incoming.forEachIndexed { index, line ->
        val text = normalized(line.text)
        if (text.isNotEmpty()) positions.getOrPut(text) { ArrayDeque() }.addLast(index)
    }
    var last = -1
    return original.map { line ->
        val queue = positions[normalized(line.text)] ?: return@map ""
        while (queue.isNotEmpty() && queue.first() <= last) queue.removeFirst()
        val index = queue.removeFirstOrNull() ?: return@map ""
        last = index
        incoming[index].translation?.takeIf { it.chineseLine() && normalized(it) != normalized(line.text) }.orEmpty()
    }
}

/** Query only the explicitly enabled lyric services. Send title, artist and duration, never the local lyric text. */
internal suspend fun DirectLyrics.published(
    title: String, artist: String, durationMs: Long, original: List<LyricLine>, allowed: List<LyricSource>,
): PublishedResult = supervisorScope {
    if (allowed.isEmpty()) return@supervisorScope PublishedResult(disabled = true)
    val titleKey = normalized(title)
    val artistKey = normalized(artist)
    if (titleKey.isEmpty() || original.none { it.text.isNotBlank() }) return@supervisorScope PublishedResult()
    try {
        val match = withTimeoutOrNull(45_000L) { translated(title,artist,durationMs) }
            ?.takeIf { it.source in allowed } ?: return@supervisorScope PublishedResult()
        val aligned = alignPublished(original, match.rows.orEmpty())
        val count = aligned.count(String::isNotBlank)
        if (count == 0) return@supervisorScope PublishedResult()
        val confident = artistKey.isNotEmpty() && normalized(match.artist) == artistKey &&
            count * 5 >= original.count { it.text.isNotBlank() } * 3
        PublishedResult(listOf(PublishedTranslation(match.source, match.id, aligned, confident)))
    } catch(e:CancellationException) { throw e } catch(_:Exception) { PublishedResult(unavailable=true) }
}
