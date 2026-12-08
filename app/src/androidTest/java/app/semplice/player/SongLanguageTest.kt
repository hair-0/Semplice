package app.semplice.player

import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.*
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SongLanguageTest {
    @Test fun titleAndLyricsShareScriptModeAndKeepTheOriginalCue() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val languages = SongLanguages(context)
        try {
            val sheet = LyricSheet(listOf(LyricLine(1250, "音乐")))
            languages.choose(id, SongTextMode(form = ChineseForm.TRADITIONAL))
            assertEquals("音樂", languages.title(id, "音乐"))
            assertEquals(LyricLine(1250, "音樂"), languages.sheet(id, "音乐", sheet).lines.single())
            languages.save(id, "音乐", sheet.lines, TextLanguage.JAPANESE, listOf("音楽", "うた"))
            languages.choose(id, SongTextMode(TextLanguage.JAPANESE, ChineseForm.SIMPLIFIED))
            assertEquals("音楽", languages.title(id, "音乐"))
            assertEquals(LyricLine(1250, "うた"), languages.sheet(id, "音乐", sheet).lines.single())
            assertEquals("音乐", sheet.lines.single().text)
            languages.choose(id, SongTextMode())
            assertEquals("音乐", languages.title(id, "音乐"))
            assertEquals(sheet, languages.sheet(id, "音乐", sheet))
        } finally { languages.choose(id, null) }
    }
}
