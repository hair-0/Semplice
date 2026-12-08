package app.semplice.player.plugins

import app.semplice.player.playback.LyricLine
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

internal fun timedText(xml: String): String {
    require(xml.length <= 512 * 1024 && !xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
    val rows = mutableListOf<LyricLine>()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    val handler = object : DefaultHandler() {
        var depth = 0
        var paragraph = -1
        var ignored = -1
        var cue: Long? = null
        val line = StringBuilder()
        override fun startElement(uri: String?, local: String, qName: String?, attrs: Attributes) {
            depth++
            require(depth <= 64)
            if (local == "p" && paragraph < 0) {
                paragraph = depth
                cue = attrs.getValue("begin")?.let(::cueMillis)
                line.clear()
            } else if (paragraph >= 0 && ignored < 0) {
                val role = (0 until attrs.length).firstOrNull { attrs.getLocalName(it) == "role" }?.let(attrs::getValue)
                if (role in setOf("x-translation", "x-roman", "x-bg")) ignored = depth
                else if (cue == null) cue = attrs.getValue("begin")?.let(::cueMillis)
            }
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (paragraph >= 0 && ignored < 0) line.append(ch, start, length)
        }
        override fun endElement(uri: String?, local: String, qName: String?) {
            if (depth == ignored) ignored = -1
            if (depth == paragraph) {
                val words = line.toString().trim().replace(Regex("\\s+"), " ")
                if (words.isNotEmpty() && cue != null) rows.add(LyricLine(cue, words))
                require(rows.size <= 5000)
                paragraph = -1
            }
            depth--
        }
    }
    parser.contentHandler = handler
    parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
    parser.parse(InputSource(StringReader(xml)))
    return portableLyrics(rows.sortedBy { it.timeMs }).decodeToString()
}
