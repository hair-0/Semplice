package app.semplice.player.script

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CatalogArtworkTest {
    private val cover = "https://coverartarchive.org/release/123/front-500".toHttpUrl()

    @Test fun fallbackIsRestrictedToTheSameEdition() {
        assertEquals(listOf("front-500", "front-250", "front"),
            artworkVariants(cover).map { it.pathSegments.last() })
        assertTrue(artworkVariants(cover).all { it.encodedPath.startsWith("/release/123/") })
        val apple = "https://is1-ssl.mzstatic.com/demo/600x600bb.jpg".toHttpUrl()
        assertEquals("100x100bb.jpg", artworkVariants(apple).last().pathSegments.last())
        val signed = apple.newBuilder().query("a=b").build()
        assertEquals(listOf(signed), artworkVariants(signed))
        assertThrows(IllegalArgumentException::class.java) { artworkVariants("https://invalid.example/img".toHttpUrl()) }
    }

    @Test fun oneRequestServesPreviewAndApprovalButNotRevokedAccess(): Unit = runBlocking {
        val cache = CatalogArtwork()
        var calls = 0
        var permitted = true
        suspend fun load(digest: String = "one") = cache.load(digest, cover, { permitted }, { it[0] == 2.toByte() }) {
            delay(1)
            calls++
            when (it.pathSegments.last()) {
                "front-500" -> throw IOException("image_http_404")
                "front-250" -> byteArrayOf(1)
                else -> byteArrayOf(2)
            }
        }
        val results = List(3) { async { load() } }.awaitAll()
        assertEquals(3, calls)
        results.first()[0] = 0
        assertArrayEquals(byteArrayOf(2), load())
        permitted = false
        assertTrue(runCatching { load() }.exceptionOrNull() is MissingPluginAccess)
        permitted = true
        load("different")
        assertEquals(6, calls)
        cache.clear()
        load()
        assertEquals(9, calls)
    }

    @Test fun clearDuringFetchPreventsRepopulationAndRateLimitStopsFallback(): Unit = runBlocking {
        val cache = CatalogArtwork()
        cache.load("one", cover, { true }, { true }) { cache.clear(); byteArrayOf(1) }
        var calls = 0
        val failure = runCatching {
            cache.load("one", cover, { true }, { true }) { calls++; throw IOException("image_http_429") }
        }.exceptionOrNull()
        assertEquals("COVER_LIMIT", failure?.message)
        assertEquals(1, calls)
    }
}
