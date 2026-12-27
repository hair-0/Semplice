package app.semplice.player

import app.semplice.player.playback.*
import app.semplice.player.plugins.*
import org.junit.Assert.*
import org.junit.Test

class LyricsGammaTest {
    @Test fun damagedDesktopPositionsCannotMoveLyricsOffScreen() {
        val bounds = LyricWindowBounds(1000, 600, 180, 88)
        val saved = mapOf("x" to Double.NaN, "y" to 2f, "width" to Float.NaN, "height" to Float.NEGATIVE_INFINITY)
        val position = LyricWindowFractions.read(saved)
        assertEquals(LyricWindowFractions(.5f, 1f, .83f, 0f), position)
        assertEquals(LyricWindowRect(85, 512, 830, 88), bounds.restore(position))
        val rotated = LyricWindowBounds(600, 1000, 180, 88)
        assertEquals(LyricWindowRect(51, 912, 498, 88), rotated.restore(position))
    }

    @Test fun originalLanguageIgnoresTranslationAndHandlesEnglishLrc() {
        val english = parseLyrics("[00:01.00]Line one\n[00:01.00]第一行\n[00:02.00]Line two")
        assertEquals(2, english.size)
        assertEquals("第一行", english[0].translation)
        assertEquals(OriginalLanguage.ENGLISH, lyricLanguage(english, "第一首歌"))
        assertEquals(OriginalLanguage.JAPANESE, lyricLanguage(english + LyricLine(3000, "そら"), "Sky"))
        assertEquals(OriginalLanguage.CHINESE, lyricLanguage(listOf(LyricLine(null, "答案")), "Answer"))
    }

    @Test fun incidentalEnglishInChineseSongStaysVisibleWhenTranslationsAreOff() {
        val lines = parseLyrics("[00:01]晴天\n[00:02]Chorus\n[00:02]副歌\n[00:03]白云")
        assertEquals(LyricLine(2000, "Chorus\n副歌"), lines[1])
        assertEquals(OriginalLanguage.CHINESE, lyricLanguage(lines, "English title"))
        val english = parseLyrics("[00:01]Rain\n[00:02]Time\n[00:02]时间\n[00:03]Clouds")
        assertEquals(LyricLine(2000, "Time", translation = "时间"), english[1])
        assertEquals(english, parseLyrics(portableLyrics(english).decodeToString()))
    }

    @Test fun publishedMatchingPreservesRepeatedLinesSkipsMissingAndRomanization() {
        val local = listOf("Wait!", "One", "Two", "Wait", "Three").map { LyricLine(null, it) }
        val incoming = listOf("wait", "Two", "Wait", "Three").mapIndexed { i, word ->
            LyricLine(i * 1000L, word)
        }
        val translated = attachTranslatedRows(incoming, listOf(
            LyricLine(0, "等一下"), LyricLine(500, "忽略"), LyricLine(1000, "ni"),
            LyricLine(2000, "再等等"), LyricLine(3000, "三")
        ))
        assertEquals(listOf("等一下", "", "", "再等等", "三"), alignPublished(local, translated))
        assertEquals(incoming, attachTranslatedRows(incoming, listOf(LyricLine(null, "无时间"))))
    }

    @Test fun verifiedFillPrefersFirstVerifiedAndNeverTouchesExistingRows() {
        val result = PublishedResult(listOf(
            PublishedTranslation(LyricSource.QQ, "ref1", listOf("晴天", "白云", "", ""), true),
            PublishedTranslation(LyricSource.AMLL, "ref2", listOf("蓝天", "云", "大海", ""), true),
            PublishedTranslation(LyricSource.KUGOU, "ref3", listOf("晴", "云", "海", "山"), false)
        ))
        val filled = requireNotNull(result.verifiedFill(listOf("天空", "", "", "")))
        assertEquals(listOf("", "白云", "大海", ""), filled.lines)
        assertEquals(setOf(LyricSource.QQ, LyricSource.AMLL), filled.references.values.toSet())
        assertNull(result.verifiedFill(listOf("天", "云", "海", "")))
    }

    @Test fun desktopWordHighlightRespectsSilentGapsAndPlainTimedLines() {
        val line = LyricLine(500, "word next", words = listOf(LyricWord(1000, 2000, 0, 4), LyricWord(3000, 4000, 5, 9)))
        assertEquals(0f, desktopWordPosition(line, 750), .01f)
        assertEquals(2f, desktopWordPosition(line, 1500), .01f)
        assertEquals(4f, desktopWordPosition(line, 2500), .01f)
        assertEquals(7f, desktopWordPosition(line, 3500), .01f)
        assertEquals(9f, desktopWordPosition(line.copy(words = emptyList()), 500), .01f)
        assertEquals(0f, desktopWordPosition(line.copy(words = emptyList()), 490), .01f)
    }

    @Test fun desktopWindowResizeAndDragStayOnScreenAfterRotation() {
        val bounds = LyricWindowBounds(1000, 600, 180, 88)
        val rect = bounds.restore(LyricWindowFractions(.5f, .5f, .8f, 0f))
        assertEquals(LyricWindowRect(100, 256, 800, 88), rect)
        assertEquals(LyricWindowRect(200, 0, 800, 88), bounds.drag(rect, 999, -999, false))
        assertEquals(LyricWindowRect(100, 256, 900, 344), bounds.drag(rect, 999, 999, true))
        assertEquals(LyricWindowRect(100, 256, 180, 88), bounds.drag(rect, -999, -999, true))
        val normalized = rect.normalized(1000, 600)
        assertEquals(rect, bounds.restore(normalized))
        val rotated = LyricWindowBounds(600, 1000, 180, 88).restore(normalized)
        assertEquals(LyricWindowRect(60, 427, 480, 147), rotated)
        assertEquals(LyricWindowRect(0, 0, 150, 80), LyricWindowBounds(150, 80, 180, 88).restore(normalized))
    }
}
