package app.semplice.player.playback

internal enum class OriginalLanguage { CHINESE, JAPANESE, ENGLISH, UNKNOWN }

internal fun String.hasHan() = any { it.code in 0x3400..0x9fff }
internal fun String.isLatinOriginal() = !hasHan() && !hasKana() && any { it in 'a'..'z' || it in 'A'..'Z' }

/** Inspect original rows before considering titles. Inline translations never determine the song language. */
internal fun lyricLanguage(lines: List<LyricLine>, title: String): OriginalLanguage {
    var han = 0
    var latin = 0
    for (line in lines) {
        val text = line.text
        if (text.hasKana()) return OriginalLanguage.JAPANESE
        if (text.hasHan()) han++ else if (text.isLatinOriginal()) latin++
    }
    return when {
        latin > han -> OriginalLanguage.ENGLISH
        title.hasKana() -> OriginalLanguage.JAPANESE
        han > 0 || title.hasHan() -> OriginalLanguage.CHINESE
        title.isLatinOriginal() -> OriginalLanguage.ENGLISH
        else -> OriginalLanguage.UNKNOWN
    }
}
