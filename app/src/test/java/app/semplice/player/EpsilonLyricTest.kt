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

    @Test fun offlineDictionaryHasBothImportFormats() {
        assertEquals("あさ",dictionaryEntry("朝\tあさ\t早晨").single().reading)
        assertEquals("あさ",dictionaryEntry("朝(P);晨 [あさ(P)] /(n) morning/(P)/EntL001/").last().reading)
        assertTrue(dictionaryEntry("not a dictionary").isEmpty())
    }

    @Test fun untrustedModelIdsAndWordTimings() {
        val raw = """{"lines":[{"id":0,"kana":"あさ","romaji":"asa"}]}"""
        assertEquals("asa",parseReadings(raw,setOf(0)).getValue(0).roman)
        assertThrows(IllegalArgumentException::class.java) { parseReadings(raw,setOf(2)) }
        val row = LyricLine(1000,"あさ")
        val parts = """[{"text":"あ","startMs":0},{"text":"さ","startMs":550}]"""
        fun verify(s: String) = estimatedWords(Json.parseToJsonElement(s).jsonArray,row,2000)
        assertEquals(1550L,verify(parts).last().startMs)
        assertThrows(IllegalArgumentException::class.java) { verify(parts.replace("さ","き")) }
        assertThrows(IllegalArgumentException::class.java) { verify(parts.replace("550","1000")) }
    }

    @Test fun staleReadingsNeverOverwriteAReplacementLyric() {
        val line = LyricLine(0,"雨")
        assertEquals(line,mergeStudy(listOf(line), mapOf(0 to StudyLine("朝", "あさ"))).single())
        val known = line.copy(vocals=Vocals(roman=VocalLayer("ame")))
        assertEquals("ame",mergeStudy(listOf(known),mapOf(0 to StudyLine("雨",roman="override"))).single().vocals?.roman?.text)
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
