package app.semplice.player

import app.semplice.player.playback.*
import app.semplice.player.updates.*
import app.semplice.player.widget.widgetLayout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class EpsilonLyricTest {
    private val song = """<tt xmlns:i="urn:itunes" xmlns:m="urn:metadata"><head>
        <transliterations><transliteration xml:lang="ja-Latn"><text for="L1">asa</text></transliteration></transliterations>
        </head><body><p begin="1s" end="3s" i:key="L1" m:agent="v1"><span begin="1s" end="3s">朝</span><span m:role="x-roman" xml:lang="ja-Hira">あさ</span><span m:role="x-bg"><span begin="1.5s" end="2.5s">あ</span></span></p></body></tt>"""

    @Test fun preserveLanesAndRejectStaleExtensions() {
        val lines = parseLyrics(song)
        val row = lines.single()
        assertEquals("朝", row.text)
        assertEquals("v1", row.vocals?.singer)
        assertEquals("あさ", row.vocals?.kana?.text)
        assertEquals("asa",row.vocals?.roman?.text)
        assertEquals("あ",row.vocals?.backing?.text)
        assertEquals(1500L,row.vocals?.backing?.words?.single()?.startMs)
        val text = portableLyrics(lines).decodeToString()
        assertEquals(lines,parseLyrics(text))
        assertEquals(lines,parseLyrics(("[ti:朝]\n" + text).replace("\n","\r\n")))
        assertNull(parseLyrics(text.replace("朝","雨")).single().vocals)
        assertEquals(lines,decodeLyricDraft(encodeLyricDraft(lines).decodeToString()))
        assertEquals(2200L,row.shifted(700).vocals?.backing?.words?.single()?.startMs)
        assertTrue(row.retime(null).vocals!!.backing!!.words.isEmpty())
    }

    @Test fun legacyExtrasRetainCuesAndReadingsWithoutBookmarks() {
        val raw = """{"0":{"source":"朝","starred":true,"kana":"あさ","roman":"asa","at":1000,"end":2000,
            "cues":[{"startMs":1000,"endMs":2000,"start":0,"end":1}]},
            "1":{"source":"雨","starred":true}}"""
        val extras = Json.decodeFromString<Map<Int, LyricExtra>>(raw).retainedLyricExtras()
        assertEquals(setOf(0), extras.keys)
        assertFalse(Json.encodeToString(extras).contains("starred"))
        val original = LyricLine(1000, "朝")
        val line = mergeLyricExtras(listOf(original), extras).single()
        assertEquals("あさ", line.vocals?.kana?.text)
        assertEquals("asa", line.vocals?.roman?.text)
        assertEquals(1000L, line.words.single().startMs)
        assertTrue(mergeLyricExtras(listOf(original.retime(1700L)), extras).single().words.isEmpty())
        assertTrue(mergeLyricExtras(listOf(original, LyricLine(1600, "雨")), extras).first().words.isEmpty())
        val timed = original.copy(words = listOf(LyricWord(1010, 1300, 0, 1)))
        assertEquals(timed.words, mergeLyricExtras(listOf(timed), extras).single().words)
    }

    @Test fun aLoopSkipsUntimedRowsAndNeverCrossesTheNextDistinctCue() {
        val rows = listOf(LyricLine(150, "A"), LyricLine(null, "B"), LyricLine(150, "C"),
            LyricLine(600, "D"), LyricLine(800, "E", endMs = 940))
        assertEquals(600L, lineEnd(rows, 0, 1200))
        assertNull(lineEnd(rows, 1, 1200))
        assertEquals(500L, lineEnd(rows, 2, 500))
        assertEquals(940L, lineEnd(rows, 4, 1200))
        assertNull(lineEnd(rows, 4, 800))
        assertNull(lineEnd(rows, 3, 500))
        assertNull(lineEnd(rows, 5, 1200))
    }

    @Test fun staleReadingsNeverOverwriteAReplacementLyric() {
        val line = LyricLine(0,"雨")
        assertEquals(line,mergeLyricExtras(listOf(line), mapOf(0 to LyricExtra("朝", "あさ"))).single())
        val known = line.copy(vocals=Vocals(roman=VocalLayer("ame")))
        assertEquals("ame",mergeLyricExtras(listOf(known),mapOf(0 to LyricExtra("雨",roman="override"))).single().vocals?.roman?.text)
    }

    @Test fun adaptiveWidgetCannotOverflowNarrowSurfaces() {
        assertEquals(1,widgetLayout(256,62,0))
        assertEquals(2,widgetLayout(120,120,5))
        assertEquals(4,widgetLayout(260,130,0))
        assertEquals(3,widgetLayout(260,185,0))
        assertEquals(5,widgetLayout(265,256,0))
    }

    @Test fun productionStillUpgradesThePreview() {
        assertTrue(checkNotNull(InstalledVersion.parse("0.1.7-epsilon")).precedes(StableVersion(0,1,7)))
        assertNull(InstalledVersion.parse("0.1.7-gamma-epsilon"))
    }
}
