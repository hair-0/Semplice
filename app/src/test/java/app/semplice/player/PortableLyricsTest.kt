package app.semplice.player

import app.semplice.player.playback.*
import org.junit.Assert.*
import org.junit.Test

class PortableLyricsTest {
    @Test fun plainRowsRetainTheirTranslationsAcrossAnExportAndExternalEditsWin() {
        val lines = listOf(LyricLine(null, "first\ncontinued", "一"), LyricLine(null, "second", "二\n三"))
        val file = portableLyrics(lines).decodeToString()
        assertTrue(file.startsWith("[semplicepairs:"))
        assertEquals("first\ncontinued\n一\nsecond\n二\n三\n", file.substringAfter('\n'))
        assertEquals(lines, parseLyrics(file))
        assertEquals(lines, parseLyrics("[ti:QA]\r\n" + file.replace("\n", "\r\n")))
        val edited = file.replace("first", "changed")
        assertEquals(parseLrc(edited.substringAfter('\n')), parseLyrics(edited))
        assertEquals("changed", parseLyrics(edited).first().text)
        val invalid = file.substringBefore('.') + ".!!!]\n" + file.substringAfter('\n')
        assertEquals(parseLrc(file.substringAfter('\n')), parseLyrics(invalid))
    }

    @Test fun otherLanguagesKeepTheirOwnLinesWordCuesAndVoices() {
        val words = listOf(LyricWord(1000, 1200, 0, 3), LyricWord(1200, 1400, 3, 6))
        val lines = listOf(
            LyricLine(1000, "source", "ziel", words, 1490L, Vocals(singer = "Alice", backing = VocalLayer("back"))),
            LyricLine(2000, "test", "test")
        )
        val exported = portableLyrics(lines).decodeToString()
        assertTrue(exported.contains("[00:01.000]ziel"))
        assertEquals(lines, parseLyrics(exported))
        assertEquals(lines, decodeLyricDraft(encodeLyricDraft(lines).decodeToString()))
    }

    @Test fun plainAndUnambiguousLrcStayPortableWithoutExtraMetadata() {
        val rows = listOf(LyricLine(1000, "Example one", "示例"), LyricLine(2000, "Example two"))
        val file = portableLyrics(rows).decodeToString()
        assertFalse(file.startsWith("[semplice"))
        assertEquals(rows, parseLyrics(file))
        assertEquals("one\ntwo\n", portableLyrics(listOf(LyricLine(null, "one"), LyricLine(null, "two"))).decodeToString())
    }
}
