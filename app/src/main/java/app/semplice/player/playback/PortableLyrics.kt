package app.semplice.player.playback

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val VOICES = "[semplicevocals:"
private const val PAIRS = "[semplicepairs:"

private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()

/** The LRC remains readable everywhere. Only describe boundaries and cues missing from plain LRC. */
@Serializable
private data class RowLayout(
    val time: Long? = null,
    val sourceRows: Int = 1,
    val translatedRows: Int = 0,
    val end: Long? = null,
    val words: List<LyricWord> = emptyList(),
    val vocals: Vocals? = null,
)

private fun lrcBody(lines: List<LyricLine>) = lines.joinToString("\n", postfix = "\n") { line ->
    val prefix = line.timeMs?.let { "[${lrcStamp(it)}]" }.orEmpty()
    (line.enhancedText().lines() + line.translation?.lines().orEmpty()).joinToString("\n") { prefix + it }
}

internal fun portableLyrics(lines: List<LyricLine>): ByteArray {
    val body = lrcBody(lines)
    val visible = body.encodeToByteArray()
    if (visible.size > MAX_LRC) return visible
    // No overhead for ordinary lyrics or existing bilingual files that already round-trip.
    val ambiguous = lines.any { it.translation != null } && parseLrc(body) != lines.map { it.copy(vocals = null) }
    val prefix: String
    val meta: String
    if (ambiguous) {
        prefix = PAIRS
        meta = Json.encodeToString(lines.map {
            RowLayout(it.timeMs, it.text.lines().size, it.translation?.lines()?.size ?: 0, it.endMs, it.words, it.vocals)
        })
    } else {
        if (lines.none { it.vocals != null }) return visible
        prefix = VOICES
        meta = Json.encodeToString(lines.map { it.vocals })
    }
    if (meta.length > MAX_LRC) return visible
    val extra = prefix + digest(body) + "." + Base64.getEncoder().encodeToString(meta.encodeToByteArray()) + "]\n"
    return if (extra.length + visible.size > MAX_LRC) visible else extra.encodeToByteArray() + visible
}

private fun restorePairs(body: String, metadata: String): List<LyricLine> {
    val layout = Json.decodeFromString<List<RowLayout>>(metadata)
    require(layout.size in 1..5_000)
    val rows = body.lineSequence().iterator()
    val result = layout.map { line ->
        require(line.sourceRows in 1..4_001 && line.translatedRows in 0..4_001)
        require(line.time == null || line.time in 0..86_400_000L)
        val prefix = line.time?.let { "[${lrcStamp(it)}]" }.orEmpty()
        fun take(n: Int) = (0 until n).joinToString("\n") {
            val row = rows.next()
            require(row.startsWith(prefix))
            row.substring(prefix.length)
        }
        val raw = take(line.sourceRows)
        val text = if (line.time != null && line.sourceRows == 1 && (line.words.isNotEmpty() || line.end != null))
            enhancedLine(line.time, raw, 0).text else raw
        val translated = if (line.translatedRows == 0) null else take(line.translatedRows)
        LyricLine(line.time, text, translated, line.words, line.end, line.vocals)
    }
    // Reject broken grouping even if the file supplies a matching checksum.
    require(validLyricDraft(result) && lrcBody(result) == body)
    return result
}

internal fun parsePortableLyrics(text: String): List<LyricLine>? {
    val edition = if (text.startsWith("[ti:", ignoreCase = true)) text.substringAfter('\n', "") else text
    val prefix = when {
        edition.startsWith(VOICES) -> VOICES
        edition.startsWith(PAIRS) -> PAIRS
        else -> return null
    }
    val body = edition.substringAfter('\n', "").replace("\r\n", "\n")
    val line = edition.substringBefore('\n').removeSuffix("\r").removePrefix(prefix).removeSuffix("]")
    if (line.length !in 66..MAX_LRC || body.length > MAX_LRC || !line.startsWith(digest(body) + ".")) return parseLrc(body)
    return try {
        val meta = Base64.getDecoder().decode(line.substring(65)).decodeToString(throwOnInvalidSequence = true)
        if (prefix == PAIRS) restorePairs(body, meta) else {
            val rows = parseLrc(body)
            val values = Json.decodeFromString<List<Vocals?>>(meta)
            require(values.size == rows.size)
            rows.mapIndexed { i, row -> row.copy(vocals = values[i]) }.also { require(validLyricDraft(it)) }
        }
    } catch (_: Exception) { parseLrc(body) }
}
