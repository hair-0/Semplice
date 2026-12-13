package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import app.semplice.player.playback.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LanguageDeltaDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun sandbox(test: suspend (Context) -> Unit) = runBlocking(Dispatchers.IO) {
        val key = "test-languages-" + UUID.randomUUID()
        val files = File(app.cacheDir, key)
        val isolated = object : ContextWrapper(app) {
            override fun getFilesDir() = files
            override fun getSharedPreferences(name: String?, mode: Int) = app.getSharedPreferences(key, mode)
        }
        try { test(isolated) } finally { files.deleteRecursively(); app.deleteSharedPreferences(key) }
    }

    @Test fun independentTitlesAndLyricsSurviveRenameAndRetimeWithoutNetwork() = sandbox { context ->
        val mode = SongTextMode(display = DisplayLanguages(title = "ja", extraTitle = "en", main = "original", sub = "zh-Hant"))
        val original = LyricSheet(listOf(LyricLine(1000L, "ひとつ"), LyricLine(2200L, "ふたつ")))
        val id = "local"
        val name = "うた"
        val texts = SongLanguages(context)
        texts.choose(null, mode)
        texts.save(id, name, original.lines, TextLanguage.CHINESE, listOf(name, "音乐", "阳光"))
        assertFalse(texts.available(id, name, TextLanguage.CHINESE))
        texts.saveTitle(id, name, TextLanguage.ENGLISH, "Song")
        assertEquals("うた · Song", texts.title(id, name))
        val loaded = SongLanguages(context)
        val shifted = original.copy(lines = original.lines.map { it.shifted(500L) })
        assertEquals(listOf("音樂", "陽光"), loaded.sheet(id, "new", shifted).lines.map { it.translation })
        assertFalse(loaded.available(id, "りんご", TextLanguage.ENGLISH))
        loaded.choose(id, SongTextMode(display = DisplayLanguages(main = "zh-Hans", sub = "original")))
        val reversed = loaded.sheet(id, name, shifted)
        assertEquals("音乐", reversed.lines.first().text)
        assertEquals("ひとつ", reversed.lines.first().translation)
        assertEquals(1500L, reversed.lines.first().timeMs)
        assertEquals(name, loaded.title(id, name))
        loaded.choose(id, null)
        assertEquals(mode, loaded.mode(id))
    }

    @Test fun gammaTranslationFileMigratesIndependentlyOfSubsequentRenames() = sandbox { context ->
        val key = MessageDigest.getInstance("SHA-256")
            .digest("x\u0000Sky\u0000CHINESE".encodeToByteArray()).toHexString()
        context.getSharedPreferences("song-language", 0).edit().putString("title:$key", "天空").apply()
        val dir = File(context.filesDir, "song-translations").apply { mkdirs() }
        File(dir, key).writeText("""{"title":"天空","digest":"old","lines":["你好"],"source":["Hello"]}""")
        val lyrics = listOf(LyricLine(0, "Hello"))
        val languages = SongLanguages(context)
        assertEquals(listOf("你好"), languages.equivalents("x", "Sky", lyrics, TextLanguage.CHINESE))
        assertEquals(listOf("你好"), SongLanguages(context).equivalents("x", "Else", lyrics, TextLanguage.CHINESE))
    }

    @Test fun previewDoesNotMutateTitleOrCacheAndExplicitNamesSurviveCompanionChanges() = sandbox { context ->
        val original = LyricSheet(listOf(LyricLine(0, "ひとつ")))
        val id = "local"
        val name = "うた"
        val languages = SongLanguages(context) { _, _ -> "错误标题" to listOf(LyricLine(0, "一个")) }
        val mode = SongTextMode(display = DisplayLanguages(title = "zh-Hans", sub = "zh-Hans"))
        assertEquals("一个", languages.sheet(id, name, original, mode, rememberSource = false).lines.single().translation)
        assertEquals(0L, languages.version(id))
        assertEquals(emptyList<String>(), languages.savedVersions(id, name))
        languages.saveTitle(id, name, TextLanguage.CHINESE, "歌曲")
        languages.sheet(id, name, original, mode)
        val offline = SongLanguages(context)
        assertEquals("歌曲", offline.title(id, name, mode))
        assertEquals("一个", offline.sheet(id, name, original, mode).lines.single().translation)
        assertEquals("音樂", offline.title(id, "音乐", SongTextMode(display = DisplayLanguages(title = "zh-Hant"))))
    }

    @Test fun anExplicitTranslationWinsOverGuessingLatinScript() = sandbox { context ->
        val lyrics = LyricSheet(listOf(LyricLine(0, "Bonjour")))
        val mode = SongTextMode(display = DisplayLanguages(main = "en", sub = "original"))
        val languages = SongLanguages(context)
        languages.save("id", "Titre", lyrics.lines, TextLanguage.ENGLISH, listOf("Title", "Hello"))
        val row = SongLanguages(context).sheet("id", "Titre", lyrics, mode).lines.single()
        assertEquals("Hello", row.text)
        assertEquals("Bonjour", row.translation)
    }

    @Test fun languageFiltersRespectCountQueueRankAndActualFallback() = sandbox { context ->
        val db = Room.inMemoryDatabaseBuilder(app, SempliceDatabase::class.java).build()
        try {
            val library = LibraryRepository(context, db)
            val store = LyricsStore(context)
            val languages = SongLanguages(context)
            val index = LanguageIndex(db, library, languages, store)
            val one = Track("a", "file:///missing", title = "雨の音")
            val two = Track("b", "file:///missing", title = "Rain")
            db.library().upsertTracks(listOf(one, two))
            val lines = listOf(LyricLine(1000L, "あめ"))
            store.saveDraft(one.id, lines)
            languages.save(one.id, one.title, lines, TextLanguage.CHINESE, listOf("雨声", "音乐"))
            val mode = SongTextMode(display = DisplayLanguages("ja", "zh-Hans", "original", "zh-Hant"))
            languages.choose(one.id, mode)
            languages.choose(two.id, mode)
            val rows = listOf(index.describe(one), index.describe(two))
            db.languages().update(rows)
            assertEquals("zh-Hant", rows.first().subTag)
            assertEquals("en", rows.last().titleTag)
            assertEquals("none", rows.last().lyricTag)
            store.saveDraft(two.id, listOf(LyricLine(0, "山"), LyricLine(1000, "音樂")))
            assertEquals("zh-Hant", index.describe(two).lyricTag)
            val selection = TrackSelection(titleLanguages = listOf("zh-Hans"), mainLanguages = listOf("ja"), subLanguages = listOf("zh-Hant"))
            assertEquals(1, library.selectionCount(selection).first())
            assertEquals(listOf("a"), library.queueTracks(selection).map { it.id })
            assertEquals(0, library.rankOf(one.id, selection))
            assertEquals(-1, library.rankOf(two.id, selection))
            assertEquals(listOf("b"), library.queueTracks(TrackSelection(mainLanguages = listOf("none"))).map { it.id })
            val all = java.util.Locale.getISOLanguages().toList() + listOf("zh-Hans", "zh-Hant", "none", "off")
            assertEquals(2, library.selectionCount(TrackSelection(titleLanguages = all, mainLanguages = all, subLanguages = all)).first())
            assertEquals(0, library.selectionCount(TrackSelection(titleLanguages = listOf("zh"))).first())
            db.library().deleteTrack(one.id)
            assertTrue(db.languages().known(listOf("a")).isEmpty())
        } finally { db.close() }
    }
}
