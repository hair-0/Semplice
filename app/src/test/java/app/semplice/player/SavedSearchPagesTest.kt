package app.semplice.player

import app.semplice.player.plugins.*
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SavedSearchPagesTest {
    @Test fun restartUsesOnlySubmittedKeywordsAndNeverReplaysAnotherProvidersCursor() = runBlocking {
        val root = Files.createTempDirectory("search-preview").toFile()
        try {
            val disk = SavedSearchPages(root, BILI_ID)
            val writer = SearchPageCache(disk)
            val result = PluginSearchPage(listOf(PluginSearchResult("BV1234567890", "曲名", "歌手")), 2)
            writer.search("歌名", 1) { result }
            writer.search("https://youtu.be/ABCdef12345", 1) { result }
            val reader = SearchPageCache(SavedSearchPages(root, BILI_ID))
            val offline = reader.search("歌名", 1) { throw IOException("offline") }
            assertEquals(result.copy(nextPage = null, stale = true), offline)
            assertNull(reader.preview("https://youtu.be/ABCdef12345"))
            assertNull(SearchPageCache(SavedSearchPages(root, YOUTUBE_ID)).preview("歌名"))
            assertTrue(runCatching { reader.search("歌名", 2) { throw IOException("offline") } }.isFailure)
            reader.forget(setOf("歌名"))
            assertNull(reader.preview("歌名"))
            val beforeDelete = reader.revision
            reader.forget()
            reader.search("迟到", 1, epoch = beforeDelete) { result }
            assertNull(reader.preview("迟到"))
            assertEquals(0, root.walkTopDown().count { it.isFile })
        } finally { root.deleteRecursively() }
    }

    @Test fun expiresOldResultsAndBoundsCachePerSource() = runBlocking {
        val root = Files.createTempDirectory("search-limit").toFile()
        var time = 1_700_000_000_000L
        try {
            val disk = SavedSearchPages(root, YOUTUBE_ID) { time }
            val cache = SearchPageCache(disk)
            repeat(22) { i ->
                time += 1000
                cache.search("query $i", 1) { PluginSearchPage(listOf(PluginSearchResult("$i", "Track $i")), null) }
            }
            assertEquals(20, root.walkTopDown().count { it.isFile })
            assertNull(disk.read("query 0"))
            assertNotNull(disk.read(" Query 21 "))
            time += 86_400_000L
            assertNull(disk.read("query 21"))
        } finally { root.deleteRecursively() }
    }
}
