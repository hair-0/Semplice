package app.semplice.player.plugins

import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricWord
import app.semplice.player.playback.portableLyrics
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

internal fun cueMillis(value: String): Long? {
    val t = value.trim()
    val seconds = when {
        t.endsWith("ms") -> t.dropLast(2).toDoubleOrNull()?.div(1000)
        t.endsWith('s') -> t.dropLast(1).toDoubleOrNull()
        else -> {
            val parts = t.split(':')
            if (parts.size !in 1..3 || parts.any { it.toDoubleOrNull() == null }) return null
            parts.fold(0.0) { total, part -> total * 60 + part.toDouble() }
        }
    }
    return seconds?.takeIf { it.isFinite() && it in 0.0..172800.0 }?.let { kotlin.math.round(it * 1000).toLong() }
}

internal fun timedText(xml: String): String = portableLyrics(ttmlLines(xml)).decodeToString()

private fun Attributes.attr(name: String) = (0 until length).firstOrNull { getLocalName(it) == name }?.let(::getValue)

/** AMLL supports both in-line translations and keyed iTunes metadata in the header. */
internal fun ttmlLines(xml: String): List<LyricLine> {
    require(xml.length <= 512 * 1024 && !xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
    val rows = mutableListOf<LyricLine>()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    val header = mutableMapOf<String, String>()
    val handler = object : DefaultHandler() {
        var depth = 0
        var paragraph = -1
        var ignored = -1
        var translated = -1
        var keyed = -1
        var zhHeader = -1
        var key: String? = null
        var cue: Long? = null
        var end: Long? = null
        var wordDepth = -1
        var wordStart = 0L
        var wordEnd: Long? = null
        var from = 0
        val line = StringBuilder()
        val chinese = StringBuilder()
        val words = mutableListOf<LyricWord>()

        override fun startElement(uri: String?, local: String, qName: String?, attrs: Attributes) {
            depth++
            require(depth <= 64)
            val lang = attrs.attr("lang")
            if (ignored >= 0 || translated >= 0) return
            if (local == "translation" && lang?.startsWith("zh", true) == true) zhHeader = depth
            if (local == "text" && zhHeader > 0) {
                keyed = depth
                key = attrs.attr("for")
                chinese.clear()
            }
            if (local == "p" && paragraph < 0 && keyed < 0) {
                paragraph = depth
                key = attrs.attr("key")
                cue = attrs.attr("begin")?.let(::cueMillis)
                end = attrs.attr("end")?.let(::cueMillis)
                line.clear()
                chinese.clear()
                words.clear()
            } else if (paragraph >= 0) {
                when (attrs.attr("role")) {
                    "x-translation" -> if ((lang == null || lang.startsWith("zh", true)) && chinese.isEmpty()) translated = depth else ignored = depth
                    "x-roman", "x-bg" -> ignored = depth
                    else -> if (wordDepth < 0) attrs.attr("begin")?.let(::cueMillis)?.let {
                        if (cue == null) cue = it
                        wordDepth = depth
                        wordStart = it
                        wordEnd = attrs.attr("end")?.let(::cueMillis)
                        from = line.length
                    }
                }
            }
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (ignored >= 0) return
            if (translated >= 0 || keyed >= 0) chinese.append(ch, start, length)
            else if (paragraph >= 0) line.append(ch, start, length)
        }
        override fun endElement(uri: String?, local: String, qName: String?) {
            if (depth == ignored) ignored = -1
            if (depth == translated) translated = -1
            if (depth == zhHeader) zhHeader = -1
            if (depth == keyed) {
                key?.let { header[it] = chinese.toString().trim().take(4000) }
                keyed = -1
            }
            if (depth == wordDepth) {
                if (wordStart >= (words.lastOrNull()?.startMs ?: cue ?: 0) && line.length > from) {
                    words.add(LyricWord(wordStart, wordEnd?.takeIf { it >= wordStart }, from, line.length))
                }
                wordDepth = -1
            }
            if (depth == paragraph) {
                val content = line.toString().trim().take(4000)
                val start = cue
                if (content.isNotEmpty() && start != null) {
                    val indent = line.indexOf(content)
                    val spans = words.mapIndexedNotNull { i, word ->
                        val a = (word.start - indent).coerceAtLeast(0)
                        val b = (word.end - indent).coerceAtMost(content.length)
                        val next = words.getOrNull(i + 1)?.startMs ?: end?.takeIf { it >= word.startMs }
                        val until = listOfNotNull(word.endMs, next).minOrNull()
                        if (b <= a || (until == null && words.size == 1)) null
                        else word.copy(start = a, end = b, endMs = until)
                    }
                    val translated = chinese.toString().trim().take(4000).ifBlank { header[key].orEmpty() }
                    rows.add(LyricLine(start, content, translated.takeIf { it.isNotBlank() },
                        spans, end?.takeIf { it >= start }))
                }
                require(rows.size <= 5000)
                paragraph = -1
            }
            depth--
        }
    }
    parser.contentHandler = handler
    parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
    parser.parse(InputSource(StringReader(xml)))
    return rows.sortedBy { it.timeMs }
}
