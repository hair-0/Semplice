package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.playback.*
import app.semplice.player.plugins.timedText
import org.junit.Assert.*
import org.junit.Test

class Lyrics017Test {
    private val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:i="urn:test">
        <head><iTunesMetadata><translations><translation xml:lang="zh-Hans">
            <text for="L1">远方</text></translation></translations></iTunesMetadata></head>
        <body><div>
            <p i:key="L1" begin="1s" end="2.2s"><span begin="1s" end="1.5s">そ</span><span begin="1.5s" end="2.2s">ら</span><span i:role="x-roman">sora</span></p>
            <p begin="4.5s"><span>みる</span><span i:role="x-translation" xml:lang="zh-Hans">看</span><span i:role="x-bg">backing</span></p>
        </div></body></tt>"""

    @Test fun blankCredentialsNeverSendTextOrRecordingMetadata() = kotlinx.coroutines.runBlocking {
        var attempts = 0
        val client = ModelClient(okhttp3.OkHttpClient.Builder().addInterceptor {
            attempts++
            throw java.io.IOException("Unexpected request")
        }.build())
        for (protocol in AiProtocol.entries) {
            val profile = AiProfile(protocol, protocol.defaultBase, "fixture", "  ")
            val text = runCatching { client.answer(profile, "translate", "private lyrics") }.exceptionOrNull()
            val recording = runCatching { client.searchRecording(profile, "private title") }.exceptionOrNull()
            assertEquals(AiIssue.CONFIGURATION, (text as? AiFailure)?.issue)
            assertEquals(AiIssue.CONFIGURATION, (recording as? AiFailure)?.issue)
        }
        assertEquals(0, attempts)
    }

    @Test fun onlyActualTranslationStepsUseTextAuthorization() {
        val local = WorkflowRecipe("qa", "Local", listOf(WorkflowStep.LANGUAGE))
        assertFalse(local.needsTranslation)
        assertFalse(local.copy(language = WorkflowLanguage.TRADITIONAL).needsTranslation)
        assertTrue(local.copy(language = WorkflowLanguage.CHINESE).needsTranslation)
        assertTrue(local.copy(language = WorkflowLanguage.JAPANESE).needsTranslation)
        assertFalse(local.copy(steps = listOf(WorkflowStep.SEARCH), language = WorkflowLanguage.JAPANESE).needsTranslation)
    }

    @Test fun timedTextRetainsTranslationsAndCuesWithoutRomanization() {
        val original = parseLyrics(xml)
        assertEquals(listOf("そら", "みる"), original.map { it.text })
        assertEquals(listOf("远方", "看"), original.map { it.translation })
        assertEquals(listOf(LyricWord(1000, 1500, 0, 1), LyricWord(1500, 2200, 1, 2)), original.first().words)
        assertEquals(original, parseLyrics(timedText(xml)))
        assertEquals(original, decodeLyricDraft(encodeLyricDraft(original).decodeToString()))
    }

    @Test fun separateEmbeddedTagsUseOnlyVerifiedTimestampMatches() {
        val source = listOf("[00:01.00]あめ\n[00:02.00]そら", "[00:01.00]雨\n[00:03.00]天空")
        val paired = embeddedLines(source)
        assertEquals(listOf("雨", null), paired.map { it.translation })
        assertEquals(listOf("あめ", "そら"), paired.map { it.text })
        assertEquals(paired, decodeLyricDraft(encodeLyricDraft(paired).decodeToString()))
    }

    @Test fun silenceBetweenWordsDoesNotBecomeAnInventedWordCue() {
        val row = LyricLine(1000, "here now", words = listOf(LyricWord(1000, 1500, 0, 4),
            LyricWord(2000, 2500, 5, 8)), endMs = 2500)
        assertEquals(row, parseLyrics(portableLyrics(listOf(row)).decodeToString()).single())
    }

    @Test fun desktopUsesTheSameCueForBothLanguagesAndIgnoresUntimedText() {
        val sheet = LyricSheet(parseLyrics(xml))
        assertNull(desktopLines(sheet, 999, DesktopLineMode.ONE))
        assertEquals("そら" to "远方", desktopLines(sheet, 1000, DesktopLineMode.BILINGUAL))
        assertEquals("そら" to "みる", desktopLines(sheet, 1000, DesktopLineMode.TWO))
        assertEquals("みる" to "", desktopLines(sheet, 4500, DesktopLineMode.ONE))
        assertNull(desktopLines(LyricSheet(parseLyrics("abc")), 8000, DesktopLineMode.BILINGUAL))
    }

    @Test fun calibratedCuesKeepRelativeTimingAndDoNotApplyOffsetTwice() {
        val lines = parseLyrics("[offset:+100]\n[00:01.00]<00:01.00>こ<00:01.23>こ<00:01.9>\n[00:01.00]此处")
        assertEquals(1100L, lines.single().timeMs)
        assertEquals(-1100L..3000L, shiftBounds(lines, 5000))
        val shifted = lines.single().shifted(-100)
        assertEquals(1000L, shifted.timeMs)
        assertEquals(1900L, shifted.endMs)
        assertEquals(1230L, shifted.words.last().startMs)
        assertEquals("此处", shifted.translation)
        assertEquals(shifted, parseLyrics(portableLyrics(listOf(shifted)).decodeToString()).single())
        assertEquals(emptyList<LyricWord>(), shifted.retime(null).words)
        assertEquals(LyricLine(null, "static"), LyricLine(null, "static").shifted(-500))
    }

    @Test fun cacheMatchesRepeatedLinesByOccurrenceEvenAfterRetimingAndEdits() {
        val input = listOf("abc", "repeat", "old", "repeat")
        val now = listOf("abc", "repeat", "new", "repeat").mapIndexed { i, text -> LyricLine(i * 2000L, text) }
        assertEquals(listOf("A", "B", "", "D"), reuseTranslations(input, listOf("A", "B", "C", "D"), now))
    }

    @Test fun modelMustReturnPreciselyOneResultPerRequestedId() {
        val expected = listOf(TranslationLine(2, "abc"), TranslationLine(7, "def"))
        assertEquals(mapOf(2 to "乙", 7 to "甲"), readTranslation("""[{"id":7,"text":"甲"},{"id":2,"text":"乙"}]""", expected))
        for (bad in listOf("[]", """[{"id":2,"text":"A"},{"id":2,"text":"B"}]""",
            """[{"id":2,"text":""},{"id":7,"text":"B"}]""", """[{"id":1,"text":"A"},{"id":7,"text":"B"}]"""))
            assertThrows(AiFailure::class.java) { readTranslation(bad, expected) }
    }

    @Test fun reformattingWhitespacePreservesValidWordBoundaries() {
        val source = LyricLine(0, "a  b", words = listOf(LyricWord(0, 1000, 0, 1), LyricWord(1000, 2000, 3, 4)))
        val changed = formattedLyrics(listOf(source), """["a b"]""").single()
        assertEquals(LyricWord(1000, 2000, 2, 3), changed.words.last())
    }
}
