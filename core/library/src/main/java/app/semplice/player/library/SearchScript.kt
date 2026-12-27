package app.semplice.player.library

import android.icu.text.Transliterator
import java.text.Normalizer
import java.util.Locale

/** One lazy ICU table per conversion. A converter is stateful, so serialize its use across workers. */
internal class LibraryTransliterator(id: String) {
    private val converter by lazy { runCatching { Transliterator.getInstance(id) }.getOrNull() }

    @Synchronized fun convert(text: String): String = try {
        converter?.transliterate(text) ?: text
    } catch (_: RuntimeException) { text }
}

private val simplified = LibraryTransliterator("Traditional-Simplified")
private val traditional = LibraryTransliterator("Simplified-Traditional")

internal fun searchScript(text: String): String {
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    return if (normalized.any { it in '㐀'..'鿿' }) simplified.convert(normalized) else normalized
}

internal fun otherScript(text: String): String? {
    if (text.none { it in '㐀'..'鿿' }) return null
    return simplified.convert(text).takeIf { it != text } ?: traditional.convert(text).takeIf { it != text }
}

internal fun searchFields(title: String, artist: String, album: String) = searchScript(listOf(title, artist, album).joinToString("\n"))
