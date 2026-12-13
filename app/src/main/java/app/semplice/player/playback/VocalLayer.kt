package app.semplice.player.playback

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Independent word offsets. A backing singer may start before the lead. */
@Serializable
internal data class VocalLayer(val text: String, val timeMs: Long? = null, val endMs: Long? = null,
    val words: List<LyricWord> = emptyList()) {
    fun shifted(delta: Long) = copy(timeMs = timeMs?.plus(delta), endMs = endMs?.plus(delta),
        words = words.map { it.copy(startMs = it.startMs + delta, endMs = it.endMs?.plus(delta)) })
    fun untimed() = copy(timeMs = null, endMs = null, words = emptyList())
    fun valid(): Boolean {
        var cursor = 0
        var at = timeMs ?: 0L
        return text.length in 1..4000 && '\u0000' !in text && at >= 0L && (endMs == null || endMs >= at) &&
            words.all {
                val ok = it.start >= cursor && it.end > it.start && it.end <= text.length &&
                    it.startMs >= at && (it.endMs == null || it.endMs >= it.startMs)
                cursor = it.end
                at = it.endMs ?: it.startMs
                ok
            }
    }
}

@Serializable
internal data class Vocals(
    val singer: String? = null,
    val roman: VocalLayer? = null,
    val kana: VocalLayer? = null,
    val backing: VocalLayer? = null,
    val backingTranslation: VocalLayer? = null,
    val backingRoman: VocalLayer? = null,
    val translated: VocalLayer? = null
) {
    val layers get() = listOfNotNull(roman, kana, backing, backingTranslation, backingRoman, translated)
    fun adjusted(delta: Long?) : Vocals {
        fun VocalLayer.adjust() = if (delta == null) untimed() else shifted(delta)
        return copy(roman = roman?.adjust(), kana = kana?.adjust(), backing = backing?.adjust(),
            backingTranslation = backingTranslation?.adjust(), backingRoman = backingRoman?.adjust(), translated = translated?.adjust())
    }
}

// Keep the visible LRC interoperable. Ignore our optional extension if another editor changed it.
private const val PREFIX = "[semplicevocals:"
private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()

internal fun portableVocals(lines: List<LyricLine>, body: String): ByteArray {
    if (lines.none { it.vocals != null }) return body.encodeToByteArray()
    val meta = Json.encodeToString(lines.map { it.vocals }).encodeToByteArray()
    val extra = PREFIX + digest(body) + "." + Base64.getEncoder().encodeToString(meta) + "]\n"
    if (extra.length + body.encodeToByteArray().size > 512 * 1024) return body.encodeToByteArray()
    return (extra + body).encodeToByteArray()
}

internal fun parsePortableVocals(text: String): List<LyricLine>? {
    // A named language edition puts its interoperable title tag before our extension.
    val edition = if (text.startsWith("[ti:", ignoreCase = true)) text.substringAfter('\n', "") else text
    if (!edition.startsWith(PREFIX)) return null
    val body = edition.substringAfter('\n', "").replace("\r\n", "\n")
    val rows = parseLrc(body)
    val line = edition.substringBefore('\n').removeSuffix("\r").removePrefix(PREFIX).removeSuffix("]")
    if (line.length !in 66..524288 || !line.startsWith(digest(body) + ".")) return rows
    return runCatching {
        val values = Json.decodeFromString<List<Vocals?>>(Base64.getDecoder().decode(line.substring(65)).decodeToString())
        require(values.size == rows.size)
        rows.mapIndexed { i, row -> row.copy(vocals = values[i]) }.also { require(validLyricDraft(it)) }
    }.getOrDefault(rows)
}
