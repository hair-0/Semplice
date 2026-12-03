package app.semplice.player

import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.decodeBackground
import app.semplice.player.design.moveCategory
import app.semplice.player.library.LibraryCategory
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.parseLyrics
import app.semplice.player.plugins.BiliBrowser
import app.semplice.player.plugins.BiliSearchPacer
import kotlinx.coroutines.test.advanceTimeBy
import app.semplice.player.plugins.PluginAudio
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.PluginSearchPage
import app.semplice.player.plugins.PluginSearchProvider
import app.semplice.player.plugins.PluginSearchResult
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.PluginTrackId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NextPlayerTest {
    @Test fun timedLyricsSupportOffsetsMultipleTimestampsAndSeekingBack() {
        val lrc = "\uFEFF[ar:QA]\n[offset:+120]\n[00:25.50][00:01.4]重唱\r\n[00:14]bridge\n[00:14.000]副歌"
        val lines = parseLyrics(lrc)
        assertEquals(listOf(LyricLine(1520, "重唱"), LyricLine(14_120, "bridge\n副歌"), LyricLine(25_620, "重唱")), lines)
        val lyrics = LyricSheet(lines)
        assertEquals(-1, lyrics.activeAt(1519))
        assertEquals(1, lyrics.activeAt(20_000))
        assertEquals(0, lyrics.activeAt(1_520))
        assertEquals(-1, LyricSheet(parseLyrics("a line\nanother")).activeAt(42))
        assertEquals(emptyList<LyricLine>(), parseLyrics("\u0000broken"))
    }

    @Test fun backgroundsAreBoundedAndEditorOrderDoesNotMutateTheOriginal() {
        val image = "0".repeat(32) + ".png"
        assertEquals(ThemeBackground(image, 60, 0, 80), decodeBackground("$image,98,-1,x"))
        assertNull(decodeBackground("../file.png,2,9,15"))
        val initial = LibraryCategory.entries.toList()
        val moved = moveCategory(initial, LibraryCategory.ARTISTS, -1)
        assertEquals(LibraryCategory.ALBUMS, initial.first())
        assertEquals(LibraryCategory.ARTISTS, moved.first())
        assertEquals(initial, moveCategory(initial, initial.first(), -1))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun verificationDuringPaginationKeepsResultsAndCanRetrySamePage() = runTest {
        val first = PluginSearchResult("BV1r7411p7R4", "First")
        val next = PluginSearchResult("BV1xpQKBpEW7", "Second")
        var calls = 0
        val source = object : PluginSearchProvider {
            override val providerId = "bilibili"
            override suspend fun search(keyword: String, page: Int): PluginSearchPage = when {
                page == 1 -> PluginSearchPage(listOf(first), 2)
                calls++ == 0 -> throw PluginFailure(PluginIssue.VERIFY)
                else -> PluginSearchPage(listOf(first, next), null)
            }
            override suspend fun tracks(sourceId: String): List<PluginTrack> = error("not called")
            override suspend fun resolveAudio(id: PluginTrackId): PluginAudio = error("not called")
        }
        val browser = BiliBrowser(source, backgroundScope, BiliSearchPacer({ testScheduler.currentTime })) { _, _ -> }
        browser.search("钢琴")
        runCurrent()
        browser.more()
        runCurrent()
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(PluginIssue.VERIFY, browser.view.value.issue)
        assertEquals("钢琴", browser.view.value.keyword)
        assertEquals(listOf(first), browser.view.value.results)
        assertFalse(browser.view.value.loading)
        browser.retry()
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(60_000)
        browser.retry()
        runCurrent()
        assertEquals(listOf(first, next), browser.view.value.results)
        assertNull(browser.view.value.issue)
    }
}
