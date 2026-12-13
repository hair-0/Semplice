package app.semplice.player.playback

import java.util.Locale
import kotlinx.serialization.Serializable

// The first three persisted spellings are retained for gamma preferences and unfinished drafts.
// Other targets carry the ISO language code used for LRC suffixes and model requests.
@Serializable
@JvmInline
internal value class TextLanguage(private val key: String) {
    init { require(key == "ORIGINAL" || key == "CHINESE" || key == "JAPANESE" ||
        key.length in 2..3 && key.all { it in 'a'..'z' }) }
    companion object {
        val ORIGINAL = TextLanguage("ORIGINAL")
        val CHINESE = TextLanguage("CHINESE")
        val JAPANESE = TextLanguage("JAPANESE")
        val ENGLISH = TextLanguage("en")
        val KOREAN = TextLanguage("ko")

        fun from(tag: String) = when (tag) {
            "original" -> ORIGINAL
            "zh", "zh-Hans", "zh-Hant" -> CHINESE
            "ja" -> JAPANESE
            else -> TextLanguage(tag)
        }
    }

    val code get() = when (key) {
        "ORIGINAL" -> "original"
        "CHINESE" -> "zh"
        "JAPANESE" -> "ja"
        else -> key
    }
    val modelName get() = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
    override fun toString() = key
}

internal enum class ChineseForm { ORIGINAL, SIMPLIFIED, TRADITIONAL }

internal val String.chineseForm get() = when (this) {
    "zh-Hans" -> ChineseForm.SIMPLIFIED
    "zh-Hant" -> ChineseForm.TRADITIONAL
    else -> ChineseForm.ORIGINAL
}

@Serializable
internal data class DisplayLanguages(
    val title: String = "original",
    val extraTitle: String? = null,
    val main: String = "original",
    val sub: String? = null,
) {
    init { listOfNotNull(title, extraTitle, main, sub).forEach { TextLanguage.from(it) } }
    val titleTargets get() = listOfNotNull(title, extraTitle).map(TextLanguage::from).distinct()
    val lyricTargets get() = listOfNotNull(main, sub).map(TextLanguage::from).distinct()
    val targets get() = (titleTargets + lyricTargets).distinct().filter { it != TextLanguage.ORIGINAL }

    fun suffix(source: String): String {
        fun label(language: String) = if (language == "original") source else language
        return listOfNotNull(label(main), sub?.let(::label)).distinct().joinToString("-")
    }
}

@Serializable internal data class SongTextMode(
    val language: TextLanguage = TextLanguage.ORIGINAL,
    val form: ChineseForm = ChineseForm.ORIGINAL,
    val bilingual: Boolean = false,
    val display: DisplayLanguages? = null,
) {
    val options: DisplayLanguages get() {
        display?.let { return it }
        val script = when (form) {
            ChineseForm.SIMPLIFIED -> "zh-Hans"
            ChineseForm.TRADITIONAL -> "zh-Hant"
            ChineseForm.ORIGINAL -> null
        }
        val tag = if (language != TextLanguage.JAPANESE && script != null) script else language.code
        return if (bilingual) DisplayLanguages(sub = script ?: "zh")
            else DisplayLanguages(title = tag, main = tag)
    }
}

/** A translation keeps its explicit code. For unlabelled sources, prefer distinctive scripts
 * and avoid guessing a regional language from punctuation or numbers. */
internal fun sourceTag(sample: String): String {
    if (sample.hasKana()) return "ja"
    if (sample.any { it in '\uac00'..'\ud7a3' || it in '\u1100'..'\u11ff' }) return "ko"
    if (sample.hasHan()) return "zh"
    if (sample.any { it in '\u0e01'..'\u0e5b' }) return "th"
    if (sample.any { it in '\u0900'..'\u097f' }) return "hi"
    if (sample.any { it in '\u0370'..'\u03ff' }) return "el"
    if (sample.any { it in '\u05d0'..'\u05ea' }) return "he"
    if (sample.any { it.lowercaseChar() in "ієїґ" }) return "uk"
    if (sample.any { it in '\u0400'..'\u04ff' }) return "ru"
    if (sample.any { it in '\u0600'..'\u06ff' }) return "ar"
    if (sample.any { it in '\u1ea0'..'\u1ef9' || it.lowercaseChar() in "ơư" }) return "vi"
    if (sample.any { it.lowercaseChar() in "ñ¿¡" }) return "es"
    if (sample.any { it.lowercaseChar() in "ãõ" }) return "pt"
    if (sample.any { it.lowercaseChar() in "ßä" }) return "de"
    if (sample.any { it.lowercaseChar() in "œèêë" }) return "fr"
    if (sample.any { it in 'a'..'z' || it in 'A'..'Z' }) return "en"
    return "und"
}

internal fun sourceLyricsTag(lines: List<LyricLine>): String {
    if (lines.isEmpty()) return "none"
    // Count original lines, not characters in a concatenated sample. An opening credit in
    // another language or a short foreign refrain must not displace the rest of the song.
    val counts = lines.asSequence().map { it.text }.filter(String::isNotBlank).take(48)
        .map { sourceTag(it.take(160)) }.filterNot { it == "und" }.groupingBy { it }.eachCount()
    return counts.maxByOrNull { it.value }?.key ?: "und"
}

internal fun isSource(target: TextLanguage, source: String) =
    target == TextLanguage.ORIGINAL || target.code == source.substringBefore('-')
