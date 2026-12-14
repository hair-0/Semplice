package app.semplice.player

import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.decodeLyricDraft
import app.semplice.player.playback.encodeLyricDraft
import app.semplice.player.playback.validLyricDraft
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ThemeAiLyricsTest {
    @Test fun manualDraftRoundTripsTimedAndUntimedLinesAndFindsLastCue() {
        val lines = listOf(LyricLine(null, "未标记"), LyricLine(120, "First"), LyricLine(null, ""),
            LyricLine(1_540, "Last"), LyricLine(1_540, "重复"))
        val encoded = encodeLyricDraft(lines)
        assertEquals(lines, decodeLyricDraft(encoded.decodeToString()))
        val sheet = LyricSheet(lines)
        assertEquals(-1, sheet.activeAt(0))
        assertEquals(1, sheet.activeAt(1_500))
        assertEquals(4, sheet.activeAt(1_540))
        assertEquals(1, sheet.activeAt(200))
        assertFalse(validLyricDraft(lines.reversed()))
        assertThrows(IOException::class.java) { encodeLyricDraft(lines.reversed()) }
    }
}
