package app.semplice.player

import app.semplice.player.playback.*
import app.semplice.player.library.TrackSelection
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LanguageDeltaTest {
    @Test fun legacyWireNamesStillDecodeWithIndependentDisplayFields() {
        val bilingual = Json.decodeFromString<SongTextMode>("""{"language":"ORIGINAL","bilingual":true,"form":"TRADITIONAL"}""")
        assertEquals(DisplayLanguages(sub = "zh-Hant"), bilingual.options)
        val japanese = Json.decodeFromString<SongTextMode>("""{"language":"JAPANESE"}""")
        assertEquals(DisplayLanguages(title = "ja", main = "ja"), japanese.options)
        val mode = SongTextMode(display = DisplayLanguages("en", "ko", "ja", "zh-Hant"))
        assertEquals(mode, Json.decodeFromString<SongTextMode>(Json.encodeToString(mode)))
        assertEquals("ja-zh-Hant", mode.options.suffix("ja"))
        assertEquals(listOf("en", "ko", "ja", "zh"), mode.options.targets.map { it.code })
        assertTrue(runCatching { DisplayLanguages("../invalid") }.isFailure)
    }

    @Test fun indexDistinguishesMissingUnknownAndActualScript() {
        assertEquals("none", sourceLyricsTag(emptyList()))
        assertEquals("und", sourceLyricsTag(listOf(LyricLine(null, "123"))))
        assertEquals("ko", sourceTag("하늘"))
        assertEquals("ja", sourceTag("海の色"))
        assertEquals("zh", sourceTag("音乐"))
        assertEquals("en", sourceTag("Sky"))
        assertEquals("fr", TextLanguage.from("fr").code)
        assertTrue(isSource(TextLanguage.CHINESE, "zh-Hant"))
        assertTrue(TrackSelection(mainLanguages = listOf("en")).byLanguage)
        assertFalse(TrackSelection().byLanguage)
    }

    @Test fun duplicateLinesReuseOnlyMatchingOriginalOccurrences() {
        val moved = listOf("One", "New", "One").mapIndexed { i, value -> LyricLine(i * 2000L, value) }
        assertEquals(listOf("甲", "", "乙"), reuseTranslations(listOf("One", "One", "Two"), listOf("甲", "乙", "丙"), moved))
    }

    @Test fun oneForeignCreditOrRefrainDoesNotDecideTheLanguageOfTheSong() {
        fun sample(vararg lyrics: String) = lyrics.map { LyricLine(null, it, translation = "翻译") }
        assertEquals("en", sourceLyricsTag(sample("作詞", "Day one", "Day two", "Day three", "おやすみ")))
        assertEquals("zh", sourceLyricsTag(sample("こんにちは", "音乐", "天边", "123")))
        assertEquals("es", sourceTag("Mañana"))
        assertEquals("vi", sourceTag("Những ngày"))
    }
}
