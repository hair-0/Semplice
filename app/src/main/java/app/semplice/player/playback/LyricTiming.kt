package app.semplice.player.playback

import java.util.Locale
import kotlinx.serialization.Serializable

/** UTF-16 offsets in the original line, [start, end). No guessed character timings. */
@Serializable
internal data class LyricWord(val startMs: Long, val endMs: Long?, val start: Int, val end: Int)

internal fun LyricLine.retime(to: Long?): LyricLine {
    if (to == timeMs) return this
    if (timeMs == null || to == null) return copy(timeMs = to, words = emptyList(), endMs = null, vocals = vocals?.adjusted(null))
    val delta = to - timeMs
    return copy(timeMs = to, endMs = endMs?.plus(delta), vocals = vocals?.adjusted(delta),
        words = words.map { it.copy(startMs = it.startMs + delta, endMs = it.endMs?.plus(delta)) })
}

/** Never clamp individual cues. A single delta keeps the gap between every pair intact. */
internal fun shiftBounds(lines: List<LyricLine>, duration: Long): LongRange {
    val timed = lines.mapNotNull { it.timeMs }
    if (timed.isEmpty()) return 0L..0L
    val auxiliary = lines.flatMap { it.vocals?.layers.orEmpty() }
    val first = minOf(timed.min(), auxiliary.minOfOrNull { it.timeMs ?: it.words.firstOrNull()?.startMs ?: Long.MAX_VALUE } ?: Long.MAX_VALUE, lines.minOf { it.words.firstOrNull()?.startMs ?: Long.MAX_VALUE })
    val last = maxOf(timed.max(), auxiliary.maxOfOrNull { it.endMs ?: it.words.lastOrNull()?.let { word -> word.endMs ?: word.startMs } ?: it.timeMs ?: 0L } ?: 0L, lines.maxOf { it.endMs ?: it.words.lastOrNull()?.let { w -> w.endMs ?: w.startMs } ?: 0L })
    return -first..(if (duration > 0) (duration - last).coerceAtLeast(0) else 86_400_000L)
}

internal fun LyricLine.shifted(delta: Long) = if (timeMs == null || delta == 0L) this else retime(timeMs + delta)

internal fun String.hasKana() = any { it.code in 0x3040..0x30ff }

private val wordTag = Regex("""<([0-9]{1,4}):([0-5][0-9])(?:[.:]([0-9]{1,3}))?>""")
internal fun enhancedLine(at: Long, value: String, offset: Long): LyricLine {
    if ('<' !in value) return LyricLine(at, value)
    val tags = wordTag.findAll(value).toList()
    if (tags.isEmpty()) return LyricLine(at, value)
    val out = StringBuilder(value.substring(0, tags.first().range.first))
    val times = tags.map { match ->
        val (_, minutes, seconds, millis) = match.groupValues
        ((minutes.toLong() * 60 + seconds.toLong()) * 1000 + millis.padEnd(3, '0').toLong() + offset).coerceAtLeast(0)
    }
    val words = mutableListOf<LyricWord>()
    tags.forEachIndexed { i, tag ->
        val from = out.length
        out.append(value, tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: value.length)
        if (from < out.length && out.substring(from).isNotBlank())
            words.add(LyricWord(times[i], times.getOrNull(i + 1), from, out.length))
    }
    val valid = times.first() >= at && times.zipWithNext().all { (a, b) -> a <= b }
    return LyricLine(at, out.toString(), words = if (valid) words else emptyList(),
        endMs = times.last().takeIf { valid && tags.last().range.last == value.lastIndex })
}

internal fun lrcStamp(ms: Long) = "%02d:%02d.%03d".format(Locale.ROOT, ms / 60000, ms / 1000 % 60, ms % 1000)

internal fun LyricLine.enhancedText(): String {
    if (timeMs == null || '\n' in text) return text
    return buildString {
        var next = 0
        for ((index, word) in words.withIndex()) {
            append(text, next, word.start)
            append('<').append(lrcStamp(word.startMs)).append('>')
            append(text, word.start, word.end)
            next = word.end
            val nextWord = words.getOrNull(index + 1)
            if (word.endMs != null && nextWord != null && (word.endMs < nextWord.startMs || nextWord.start > word.end))
                append('<').append(lrcStamp(word.endMs)).append('>')
        }
        append(text, next, text.length)
        (endMs ?: words.lastOrNull()?.endMs)?.let { append('<').append(lrcStamp(it)).append('>') }
    }
}

internal fun mergeLyricRows(rows: List<LyricLine>): List<LyricLine> {
    val groups = rows.groupBy { it.timeMs }
    // A Chinese song may have an incidental English section marker (e.g. bridge).
    // Determine the dominant language from the first row at each timestamp, before pairing.
    val language = lyricLanguage(groups.values.map { it.first() }, "")
    return groups.entries.sortedBy { it.key }.map { (_, group) ->
        val unique = group.distinctBy { it.text }
        val line = unique.first()
        val other = unique.getOrNull(1)?.text
        when {
            unique.size == 1 -> line
            unique.size == 2 && (language == OriginalLanguage.JAPANESE ||
                language == OriginalLanguage.ENGLISH && line.text.isLatinOriginal()) &&
                other != null && !other.hasKana() && other.hasHan() ->
                line.copy(translation = other)
            else -> line.copy(text = unique.joinToString("\n") { it.text }.take(4000))
        }
    }
}

/** Some tags expose separate original and translated USLT values. Align only matching clocks. */
internal fun embeddedLines(payloads: List<String>): List<LyricLine> {
    val sheets = payloads.map(::parseLyrics).filter { it.isNotEmpty() }
    val original = sheets.firstOrNull { sheet -> sheet.any { it.text.hasKana() } }
        ?: sheets.firstOrNull { sheet -> sheet.any { it.text.isLatinOriginal() } && sheet.none { it.text.hasHan() } }
        ?: return sheets.firstOrNull().orEmpty()
    val chinese = sheets.firstOrNull { sheet ->
        sheet.none { it.text.hasKana() } && sheet.any { line -> line.text.any { it.code in 0x3400..0x9fff } }
    } ?: return original
    val plain = original.size == chinese.size && original.all { it.timeMs == null } && chinese.all { it.timeMs == null }
    val byTime = chinese.filter { it.timeMs != null }.associateBy { it.timeMs }
    return original.mapIndexed { index, line ->
        val translated = if (plain) chinese[index] else byTime[line.timeMs]
        line.copy(translation = line.translation ?: translated?.text)
    }
}
