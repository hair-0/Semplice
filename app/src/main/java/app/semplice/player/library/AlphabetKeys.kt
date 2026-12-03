package app.semplice.player.library

import android.icu.text.Transliterator
import java.text.Normalizer
import java.util.Locale

private val hanLatin = ThreadLocal.withInitial {
    runCatching { Transliterator.getInstance("Han-Latin") }.getOrNull()
}
private val accents = Regex("\\p{M}+")

internal fun alphabetSortKey(text: String): String {
    val original = text.trim()
    val romanized = if (original.any { it in '\u3400'..'\u9fff' || it in '\uf900'..'\ufaff' }) {
        runCatching { hanLatin.get()?.transliterate(original) }.getOrNull() ?: original
    } else original
    val normalized = Normalizer.normalize(romanized, Normalizer.Form.NFKD)
        .replace(accents, "").uppercase(Locale.ROOT)
    val first = normalized.firstOrNull()
    val section = when {
        first == null -> '~'
        first.isDigit() -> '0'
        first in 'A'..'Z' -> first
        else -> '~'
    }
    return "$section$normalized"
}

data class AlphabetBucket(val bucket: String, val count: Int)

internal fun alphabetPositions(buckets: List<AlphabetBucket>): Map<String, Int> = buildMap {
    var offset = 0
    for (bucket in buckets) {
        put(bucket.bucket.takeUnless { it.isEmpty() || it == "~" } ?: "#", offset)
        offset += bucket.count
    }
}
