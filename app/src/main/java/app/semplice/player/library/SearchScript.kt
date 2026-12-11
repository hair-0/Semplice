package app.semplice.player.library

import android.icu.text.Transliterator
import java.util.Locale

private val simplified = ThreadLocal.withInitial { Transliterator.getInstance("Traditional-Simplified") }
private val traditional = ThreadLocal.withInitial { Transliterator.getInstance("Simplified-Traditional") }

internal fun searchScript(text: String): String {
    val normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    return if (normalized.any { it in '㐀'..'鿿' }) runCatching { simplified.get()!!.transliterate(normalized) }.getOrDefault(normalized) else normalized
}

internal fun otherScript(text: String): String? {
    if (text.none { it in '㐀'..'鿿' }) return null
    return runCatching {
        simplified.get()!!.transliterate(text).takeIf { it != text } ?: traditional.get()!!.transliterate(text).takeIf { it != text }
    }.getOrNull()
}

internal fun searchFields(title: String, artist: String, album: String) = searchScript(listOf(title, artist, album).joinToString("\n"))
