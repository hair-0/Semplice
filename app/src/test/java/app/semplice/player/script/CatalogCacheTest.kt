package app.semplice.player.script

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CatalogCacheTest {
    private val apple = "https://itunes.apple.com/search?term=test".toHttpUrl()
    private fun response(body: String, status: Int = 200) = buildJsonObject {
        put("status", status)
        put("body", body)
    }
    private val good = response("""{"results":[{"trackId":7,"trackName":"Waves"}]}""")

    @Test fun rejectsProviderErrorEnvelopesEmptyAndMalformedSuccesses() {
        val cache = CatalogCache()
        for (invalid in listOf(response("{}"), response("null"), response("{bad"),
            response("""{"error":"limited"}"""), response("""{"results":[]}"""),
            response("""{"results":[null,{"trackName":"No ID"}]}"""),
            response("""{"results":[{"trackId":true,"trackName":"Not numeric"}]}"""),
            response("""{"results":[{"trackId":"1","trackName":"Not numeric"}]}"""),
            response("""{"results":[{"trackId":-53,"trackName":"Negative"}]}"""),
            response("""{"results":[{"trackId":99999999999999999,"trackName":"Too large"}]}"""),
            response("""{"error":"blocked","results":[{"trackId":1,"trackName":"Waves"}]}"""),
            response(good.str("body"), 429))) {
            cache.remember(apple, invalid, 5, cache.generation)
            assertNull(cache.lookup(apple, 6))
        }
        for ((endpoint, body) in listOf(
            apple.toString() to good.str("body"),
            "https://api.deezer.com/search" to """{"data":[{"id":1,"title":"A"}]}""",
            "https://musicbrainz.org/ws/2/recording" to """{"recordings":[{"id":"13421024-0212-4212-9232-000123456789","title":"B"}]}""",
            "https://lrclib.net/api/search" to """[{"id":5,"trackName":"C","syncedLyrics":"[00:01]"}]""",
        )) assertTrue(cacheableCatalogReply(endpoint.toHttpUrl(), response(body)))
    }

    @Test fun byteOrderMarksAreAcceptedAndUnusableLyricRowsAreNotCached() {
        assertTrue(cacheableCatalogReply(apple, response("\uFEFF" + good.str("body"))))
        val endpoint = "https://lrclib.net/api/search".toHttpUrl()
        fun accepts(plain: String, synced: JsonElement = JsonNull, instrumental: Boolean = false): Boolean {
            val item = buildJsonObject {
                put("id", 5); put("trackName", "Test")
                put("plainLyrics", plain); put("syncedLyrics", synced); put("instrumental", instrumental)
            }
            return cacheableCatalogReply(endpoint, response(JsonArray(listOf(item)).toString()))
        }
        assertFalse(accepts("  ", buildJsonObject {}))
        assertFalse(accepts("placeholder", instrumental = true))
        assertFalse(accepts("x".repeat(170_001)))
        assertTrue(accepts("fixture", buildJsonArray {}))
    }

    @Test fun refreshExpiryAndPermissionChangesAreFinal() {
        val cache = CatalogCache()
        val old = cache.generation
        cache.remember(apple, good, 1, old)
        assertEquals(good, cache.lookup(apple, 300_000))
        assertNull(cache.lookup(apple, 300_001))
        cache.remember(apple, good, 301_000, old)
        cache.refresh(listOf(apple))
        cache.remember(apple, good, 301_001, old)
        assertNull(cache.lookup(apple, 301_002))
        val pending = cache.generation
        cache.clear()
        cache.remember(apple, good, 302_000, pending)
        assertNull(cache.lookup(apple, 302_001))
    }

    @Test fun evictsLeastRecentlyUsedEntriesAndBoundsMemory() {
        val cache = CatalogCache(maxBytes = 705)
        val urls = (0..2).map { apple.newBuilder().addQueryParameter("n", it.toString()).build() }
        fun add(i: Int) = cache.remember(urls[i], good, 0, cache.generation)
        add(0)
        add(1)
        assertEquals(good, cache.lookup(urls[0], 1))
        add(2)
        assertNull(cache.lookup(urls[1], 2))
        assertEquals(good, cache.lookup(urls[0], 2))
        assertEquals(good, cache.lookup(urls[2], 2))
    }
}
