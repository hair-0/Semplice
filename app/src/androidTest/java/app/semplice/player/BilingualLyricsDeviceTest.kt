package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BilingualLyricsDeviceTest {
    @Test fun replacingReviewedRowsIsAtomicAndUndoableAcrossRestart() = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "lyric-test-" + UUID.randomUUID()
        val scratch = File(app.cacheDir, name)
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = scratch
            override fun getSharedPreferences(key: String?, mode: Int) = app.getSharedPreferences(name, mode)
        }
        try {
            val languages = SongLanguages(context)
            val id = "id"
            val title = "Sky"
            val target = TextLanguage.CHINESE
            val original = listOf(LyricLine(1000, "Sky", translation = "蓝天"),
                LyricLine(2000, "Sun", words = listOf(LyricWord(2000, 2300, 0, 3))))
            val initial = languages.equivalents(id, title, original, target)
            assertEquals(listOf("蓝天", ""), initial)
            languages.save(id, title, original, target, listOf(title, "天空", "太阳"),
                origin = "online", expected = initial)
            val filled = languages.equivalents(id, title, original, target)
            assertEquals(listOf("蓝天", "太阳"), filled)
            val stale = runCatching { languages.save(id, title, original, target, listOf(title, "A", "B"),
                origin = "online", replace = setOf(0), expected = initial) }
            assertTrue(stale.exceptionOrNull() is LyricsChanged)
            languages.save(id, title, original, target, listOf(title, "天空", "日"),
                origin = "online", replace = setOf(0), expected = filled)
            val reloaded = SongLanguages(context)
            val shifted = original.map { it.shifted(500) }
            assertEquals(listOf("天空", "太阳"), reloaded.equivalents(id, title, shifted, target))
            assertTrue(reloaded.canUndo(id, title))
            assertTrue(reloaded.undo(id, title, shifted))
            assertEquals(filled, reloaded.equivalents(id, title, shifted, target))
            assertFalse(reloaded.canUndo(id, title))
            assertFalse(reloaded.undo(id, title, shifted))
            assertEquals(ChineseForm.TRADITIONAL, reloaded.nextChineseForm(ChineseForm.ORIGINAL, "音乐"))
            assertEquals(ChineseForm.SIMPLIFIED, reloaded.nextChineseForm(ChineseForm.ORIGINAL, "音樂"))
        } finally {
            scratch.deleteRecursively()
            app.deleteSharedPreferences(name)
        }
    }

    @Test fun displayAndRetimeKeepOriginalAndTranslateOnlyMissingLines() = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "lyric-test-" + UUID.randomUUID()
        val scratch = File(app.cacheDir, name)
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = scratch
            override fun getSharedPreferences(key: String?, mode: Int) = app.getSharedPreferences(name, mode)
        }
        val store = LyricsStore(context)
        val id = "test"
        val title = "にほんご"
        val first = LyricLine(1000, "ひとつ", words = listOf(LyricWord(1000, 1800, 0, 3)))
        val second = LyricLine(2000, "ふたつ")
        val original = listOf(first, second)
        var companion = listOf(LyricLine(1000, "第一"), LyricLine(2000, "第二"))
        val languages = SongLanguages(context) { _, _ -> title to companion }
        val paired = SongTextMode(bilingual = true)
        try {
            languages.choose(id, paired)
            store.saveDraft(id, original)
            val displayed = languages.sheet(id, title, store.load(id, null))
            assertEquals(listOf("第一", "第二"), displayed.lines.map { it.translation })
            assertEquals(original, store.load(id, null).lines)
            val revision = store.revision.value
            val shifted = original.map { it.shifted(1000) }
            store.saveDraft(id, shifted, LyricBaseline(original, null))
            assertTrue(store.revision.value > revision)
            val remapped = languages.sheet(id, title, store.load(id, null))
            assertEquals("第一", remapped.lines[0].translation)
            assertEquals(2000L, remapped.lines[0].words.single().startMs)
            assertEquals("第二", remapped.lines[1].translation)
            val changed = shifted.toMutableList().apply { set(1, second.copy(timeMs = 3000, text = "みっつ")) }
            store.saveDraft(id, changed, LyricBaseline(shifted, null))
            val partial = languages.sheet(id, title, store.load(id, null))
            assertEquals(listOf("第一", null), partial.lines.map { it.translation })
            val stale = runCatching { store.saveDraft(id, original, LyricBaseline(shifted, null)) }.exceptionOrNull()
            assertTrue(stale is LyricsChanged)
            assertEquals(changed, store.load(id, null).lines)
            companion = emptyList()
            assertEquals("第一", languages.sheet(id, title, store.load(id, null)).lines.first().translation)
            languages.rememberConsent("provider-a")
            assertTrue(languages.consented("provider-a"))
            assertFalse(languages.consented("provider-b"))
            assertEquals(paired, SongLanguages(context).mode(id))
        } finally {
            scratch.deleteRecursively()
            app.deleteSharedPreferences(name)
        }
        Unit
    }
}
