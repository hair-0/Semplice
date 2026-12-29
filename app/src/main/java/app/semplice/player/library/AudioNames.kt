package app.semplice.player.library

import java.text.Normalizer

internal enum class NamePattern { TITLE, TITLE_ARTIST, ARTIST_TITLE, CUSTOM }

internal data class AudioRename(val before: String, val after: String, val lyrics: Boolean)

internal fun audioName(before: String, tags: TrackTags, pattern: NamePattern, custom: String): String? {
    val extension = before.substringAfterLast('.', "")
    if (!extension.matches(Regex("[a-zA-Z0-9]{1,12}"))) return null
    val raw = when (pattern) {
        NamePattern.TITLE -> tags.title
        NamePattern.TITLE_ARTIST -> listOf(tags.title, tags.artist).filter(String::isNotBlank).joinToString(" - ")
        NamePattern.ARTIST_TITLE -> listOf(tags.artist, tags.title).filter(String::isNotBlank).joinToString(" - ")
        NamePattern.CUSTOM -> custom.trim().let { if (it.endsWith(".$extension", true)) it.dropLast(extension.length + 1) else it }
    }
    val safe = Normalizer.normalize(raw, Normalizer.Form.NFC).map { c ->
        if (c.isISOControl() || c in "\\/:*?\"<>|" || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069') '_' else c
    }.joinToString("").trim { it.isWhitespace() || it == '.' }
    // Preserve Unicode code points, leave space for the original (case-sensitive) extension and LRC.
    var end = 0
    var bytes = 0
    while (end < safe.length) {
        val code = safe.codePointAt(end)
        bytes += when { code < 128 -> 1; code < 2048 -> 2; code < 65536 -> 3; else -> 4 }
        if (bytes > 240) break
        end += Character.charCount(code)
    }
    val stem = safe.take(end).trimEnd { it.isWhitespace() || it == '.' }
    return if (stem.isBlank()) null else "$stem.$extension"
}

internal fun String.lrcName() = substringBeforeLast('.') + ".lrc"
