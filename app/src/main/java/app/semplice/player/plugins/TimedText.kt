package app.semplice.player.plugins

import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricWord
import app.semplice.player.playback.portableLyrics
import app.semplice.player.playback.VocalLayer
import app.semplice.player.playback.Vocals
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


private enum class Part { LEAD, TRANSLATION, ROMAN, KANA, BACK, BACK_TRANSLATION, BACK_ROMAN }

private class Lane {
    val text = StringBuilder()
    val words = mutableListOf<LyricWord>()
    var begin: Long? = null
    var end: Long? = null
    fun build(): VocalLayer? {
        val value = text.toString().trim().take(4000)
        if (value.isEmpty()) return null
        val indent = text.indexOf(value)
        val start = begin ?: words.firstOrNull()?.startMs
        val finish = end?.takeIf { it >= (start ?: 0) }
        val timings = words.mapIndexedNotNull { i, w ->
            val a = (w.start - indent).coerceAtLeast(0)
            val b = (w.end - indent).coerceAtMost(value.length)
            val next = words.getOrNull(i + 1)?.startMs ?: finish
            val last = listOfNotNull(w.endMs,next).minOrNull()
            if (a >= b || (last == null && words.size == 1)) null else w.copy(start=a, end=b, endMs=last)
        }
        return VocalLayer(value,start,finish,timings).let { if (it.valid()) it else it.copy(words=emptyList()) }
    }
}

private data class Tag(val part: Part?, val offset: Int, val start: Long?, val end: Long?)

/** Support both in-line AMLL roles and keyed iTunes tracks without merging backing vocals into the lead. */
internal fun ttmlLines(xml: String): List<LyricLine> {
    require(xml.length <= 512 * 1024 && !xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
    val rows = mutableListOf<LyricLine>()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    val headers = mutableMapOf<String, MutableMap<Part,VocalLayer>>()
    val handler = object : DefaultHandler() {
        val stack = mutableListOf<Tag>()
        var block = -1
        var header: Part? = null
        var key: String? = null
        var singer: String? = null
        val lanes = mutableMapOf<Part,Lane>()
        override fun startElement(uri: String?, local: String, qName: String?, attrs: Attributes) {
            require(stack.size < 64)
            val role = attrs.attr("role")
            val lang = attrs.attr("lang").orEmpty()
            val chinese = lang.isBlank() || lang.startsWith("zh",true)
            val kana = lang.contains("Hira",true) || lang.contains("Kana",true)
            val start = attrs.attr("begin")?.let(::cueMillis)
            val end = attrs.attr("end")?.let(::cueMillis)
            val parent = stack.lastOrNull()?.part
            if (local == "translation") header = if (chinese) Part.TRANSLATION else null
            if (local == "transliteration") header = if (kana) Part.KANA else Part.ROMAN
            val root = block < 0 && (local == "p" || (local == "text" && header != null))
            val part = when {
                root -> {
                    lanes.clear()
                    block = stack.size
                    key = attrs.attr(if (local == "p") "key" else "for")
                    singer = attrs.attr("agent")?.take(100)
                    if (local == "p") Part.LEAD else header
                }
                parent == null -> null
                role == "x-bg" -> when(parent) {
                    Part.TRANSLATION -> Part.BACK_TRANSLATION
                    Part.ROMAN -> Part.BACK_ROMAN
                    else -> Part.BACK
                }
                role == "x-translation" -> when {
                    !chinese -> null
                    parent == Part.BACK -> Part.BACK_TRANSLATION
                    else -> Part.TRANSLATION
                }
                role == "x-roman" -> when {
                    parent == Part.BACK -> Part.BACK_ROMAN
                    kana -> Part.KANA
                    else -> Part.ROMAN
                }
                else -> parent
            }
            val lane = part?.let { lanes.getOrPut(it) { Lane() } }
            if (lane != null && (root || part != parent)) {
                if (lane.begin == null) lane.begin = start
                if (end != null) lane.end = end
            }
            stack.add(Tag(part,lane?.text?.length ?: 0,if (root) null else start,end))
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            stack.lastOrNull()?.part?.let { lanes[it]?.text?.append(ch,start,length) }
        }
        override fun endElement(uri: String?, local: String, qName: String?) {
            val tag = stack.removeAt(stack.lastIndex)
            if (local == "translation" || local == "transliteration") header = null
            val lane = lanes[tag.part]
            val at = tag.start
            if (lane != null && at != null && lane.text.length > tag.offset &&
                tag.offset >= (lane.words.lastOrNull()?.end ?: 0) && at >= (lane.words.lastOrNull()?.startMs ?: 0L)) {
                lane.words.add(LyricWord(at,tag.end?.takeIf { it >= at },tag.offset,lane.text.length))
            }
            if (stack.size != block) return
            block = -1
            val entries = lanes.mapNotNull { (k,v) -> v.build()?.let { k to it } }.toMap()
            if (local == "text") {
                key?.let { headers.getOrPut(it) { mutableMapOf() }.putAll(entries) }
                return
            }
            val lead = entries[Part.LEAD] ?: return
            val start = lead.timeMs ?: return
            val merged = headers[key].orEmpty() + entries
            val translation = merged[Part.TRANSLATION]
            val extra = Vocals(singer,merged[Part.ROMAN],merged[Part.KANA],merged[Part.BACK],
                merged[Part.BACK_TRANSLATION],merged[Part.BACK_ROMAN],translation?.takeIf { it.words.isNotEmpty() })
            rows.add(LyricLine(start,lead.text,translation?.text,lead.words,lead.endMs,
                extra.takeUnless { it == Vocals() }))
            require(rows.size <= 5000)
        }
    }
    parser.contentHandler = handler
    parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
    parser.parse(InputSource(StringReader(xml)))
    return rows.sortedBy { it.timeMs }
}
