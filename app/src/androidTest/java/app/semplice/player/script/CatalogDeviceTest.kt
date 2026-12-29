package app.semplice.player.script

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No provider traffic. The interceptor runs inside the real cancellable HTTP call. */
@RunWith(AndroidJUnit4::class)
class CatalogDeviceTest {
    @Test fun imageRetriesTransientErrorsAndRejectsEmptyMarkupAndExcessiveResponses(): Unit = runBlocking {
        val url = "https://coverartarchive.org/release/demo/front-500".toHttpUrl()
        var calls = 0
        var type = "image/png"
        var payload = byteArrayOf(1, 2, 3)
        val transport = CatalogTransport(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (++calls == 1) 503 else 200).message("fixture").header("Content-Type", type)
                .body(payload.toResponseBody()).build()
        }.build()) { CatalogRoute(null) { true } }
        suspend fun image() = transport.image(url, listOf(url.host)) { true }
        assertArrayEquals(payload, image())
        assertEquals(2, calls)
        type = "text/html"
        assertEquals("invalid", runCatching { image() }.exceptionOrNull()?.message)
        type = "image/jpeg"
        payload = byteArrayOf()
        assertTrue(runCatching { image() }.isFailure)
        payload = ByteArray(MAX_PACKAGE_BYTES + 1)
        assertEquals("size", runCatching { image() }.exceptionOrNull()?.message)
    }

    @Test fun signedSearchLimitsRetriesRejectsRedirectsAndChecksRevocation(): Unit = runBlocking {
        val request = okhttp3.Request.Builder().url("https://www.youtube.com/results?search_query=test").build()
        val calls = AtomicInteger()
        var code = 412
        val client = CatalogTransport(OkHttpClient.Builder().addInterceptor { call ->
            val status = if (calls.incrementAndGet() == 1) code else 200
            Response.Builder().request(call.request()).protocol(Protocol.HTTP_1_1).code(status)
                .message("offline").header("Location", "https://www.youtube.com/watch?v=demo")
                .body("test".toResponseBody()).build()
        }.build()) { CatalogRoute(null) { true } }
        suspend fun lookup(valid: () -> Boolean = { true }) =
            client.lookup("youtube", true, request, listOf("www.youtube.com"), valid)
        for (status in listOf(412, 429, 403, 302, 503)) {
            calls.set(0)
            code = status
            val (result, data) = lookup()
            when (status) {
                503 -> {
                    assertEquals(200L, result.num("status"))
                    assertEquals("test", data.decodeToString())
                }
                302 -> assertEquals("redirect", result.str("error"))
                else -> {
                    assertEquals(status.toLong(), result.num("status"))
                    assertTrue(data.isEmpty())
                }
            }
            assertEquals(if (status == 503) 2 else 1, calls.get())
        }
        calls.set(0)
        code = 200
        val error = runCatching { lookup { calls.get() == 0 } }.exceptionOrNull()
        assertTrue(error is MissingPluginAccess)
    }

    @Test fun sourceRetryUsesReviewedTitleAndArtistButNeverReplacesAnEditedSearch() {
        fun params(retry: Boolean) = buildJsonObject {
            putJsonObject("fields") { put("title", "Changed"); put("artist", "") }
            putJsonObject("data") {
                if (retry) put("source", "Apple Music")
                putJsonObject("lookup") { put("title", "音樂"); put("artist", "樂隊") }
                putJsonObject("track") { put("title", "Original"); put("artist", "Artist") }
            }
        }
        assertTrue(catalogVariants(params(false)).isEmpty())
        val variants = catalogVariants(params(true))
        assertEquals("音乐", variants["alternateTitle"])
        assertEquals("乐队", variants["alternateArtist"])
        assertEquals("音樂", variants["originalTitle"])
        val batch = buildJsonObject {
            putJsonObject("fields") {}
            putJsonObject("track") { put("title", "音乐") }
        }
        assertEquals("音樂", catalogVariants(batch)["alternateTitle"])
    }

    private val domains = listOf("itunes.apple.com", "api.deezer.com")
    private val apple = "https://itunes.apple.com/search?term=test"
    private val good = """{"results":[{"trackId":12,"trackName":"Test"}]}"""

    private fun client(body: (String) -> String) = byteClient { body(it).encodeToByteArray() }

    // Intercepted responses must not depend on the emulator acquiring its first network.
    private fun byteClient(
        route: () -> CatalogRoute = { CatalogRoute(null) { true } },
        body: (String) -> ByteArray,
    ) = CatalogTransport(
        OkHttpClient.Builder().addInterceptor { call ->
            val request = call.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("offline")
                .body(body(request.url.host).toResponseBody()).build()
        }.build(), route
    )

    private fun requests(both: Boolean = false, refresh: Boolean = false) = buildJsonObject {
        putJsonArray("urls") {
            add(apple)
            if (both) add("https://api.deezer.com/search?q=test")
        }
        put("refresh", refresh)
    }

    @Test fun fastResponseArrivesWhileAnotherProviderIsStillPending() = runBlocking {
        val release = CountDownLatch(1)
        val catalog = client { host ->
            if (host == domains.first()) {
                release.await(7, TimeUnit.SECONDS)
                good
            } else """{"data":[{"id":91,"title":"Test"}]}"""
        }
        val out = Channel<JsonObject>(2)
        val search = launch { catalog.progressive(requests(both = true), domains, out) { true } }
        try {
            assertEquals(1L, withTimeout(12_000) { out.receive() }.num("index"))
        } finally { release.countDown() }
        search.join()
        assertEquals(0L, out.receive().num("index"))
        catalog.progressive(requests(both = true), domains, out) { true }
        repeat(2) { assertEquals("true", out.receive().str("cached")) }
    }

    @Test fun invalidUtf8IsIsolatedAndOnlyTheDamagedProviderNeedsAnotherRequest() = runBlocking {
        val calls = AtomicInteger()
        val catalog = byteClient { host ->
            if (host == domains.first()) {
                if (calls.incrementAndGet() == 1) byteArrayOf(0xc2.toByte()) else good.encodeToByteArray()
            } else """{"data":[{"id":91,"title":"Test"}]}""".encodeToByteArray()
        }
        val out = Channel<JsonObject>(2)
        suspend fun results(): List<JsonObject> {
            catalog.progressive(requests(both = true), domains, out) { true }
            return listOf(out.receive(), out.receive()).sortedBy { it.num("index") }
        }
        val first = results()
        assertEquals("invalid", first[0].getValue("result").jsonObject.str("error"))
        assertEquals(200L, first[1].getValue("result").jsonObject.num("status"))
        val second = results()
        assertEquals(good, second[0].getValue("result").jsonObject.str("body"))
        assertEquals("false", second[0].str("cached"))
        assertEquals("true", second[1].str("cached"))
        assertEquals(2, calls.get())
    }

    @Test fun switchingNetworksDiscardsTheOldResponseAndCachesOnlyTheNewOne() = runBlocking {
        val generation = AtomicInteger()
        val calls = AtomicInteger()
        val route = {
            val start = generation.get()
            CatalogRoute(null) { generation.get() == start }
        }
        val catalog = byteClient(route) {
            if (calls.incrementAndGet() == 1) {
                generation.incrementAndGet()
                byteArrayOf(0xc2.toByte())
            } else good.encodeToByteArray()
        }
        val out = Channel<JsonObject>(1)
        repeat(2) { attempt ->
            catalog.progressive(requests(), domains, out) { true }
            val row = out.receive()
            assertEquals(good, row.getValue("result").jsonObject.str("body"))
            assertEquals((attempt > 0).toString(), row.str("cached"))
        }
        assertEquals(2, calls.get())
    }

    @Test fun continuousNetworkChangesExhaustOneRetryWithoutKeepingStaleResults() = runBlocking {
        val calls = AtomicInteger()
        val catalog = byteClient({ CatalogRoute(null) { calls.get() > 2 } }) {
            calls.incrementAndGet()
            good.encodeToByteArray()
        }
        val out = Channel<JsonObject>(1)
        catalog.progressive(requests(), domains, out) { true }
        assertEquals("connection", out.receive().getValue("result").jsonObject.str("error"))
        assertEquals(2, calls.get())
        catalog.progressive(requests(), domains, out) { true }
        val recovered = out.receive()
        assertEquals("false", recovered.str("cached"))
        assertEquals(good, recovered.getValue("result").jsonObject.str("body"))
        assertEquals(3, calls.get())
    }

    @Test fun errorsAreNotCachedAndRefreshMakesOnlyOneNewRequest() = runBlocking {
        val calls = AtomicInteger()
        val catalog = client { if (calls.incrementAndGet() == 1) """{"error":"retry"}""" else good }
        val out = Channel<JsonObject>(1)
        suspend fun cached(refresh: Boolean): String {
            catalog.progressive(requests(refresh = refresh), domains, out) { true }
            return out.receive().str("cached")
        }
        assertEquals("false", cached(false))
        assertEquals("false", cached(false))
        assertEquals("true", cached(false))
        assertEquals("false", cached(true))
        assertEquals("true", cached(false))
        assertEquals(3, calls.get())
    }

    @Test fun clearingOrRevokingInFlightCannotRepopulateTheCache() = runBlocking {
        val calls = AtomicInteger()
        val granted = AtomicBoolean(true)
        lateinit var catalog: CatalogTransport
        catalog = client {
            when (calls.incrementAndGet()) {
                1 -> catalog.clear() // memory pressure
                2 -> { granted.set(false); catalog.clear() }
            }
            good
        }
        val out = Channel<JsonObject>(1)
        suspend fun search() = catalog.progressive(requests(), domains, out) { granted.get() }
        search()
        assertEquals("false", out.receive().str("cached"))
        try {
            search()
            fail("a revoked request must not return data")
        } catch (e: MissingPluginAccess) {
            assertEquals("network", e.grant)
        }
        assertTrue(out.tryReceive().isFailure)
        assertEquals(2, calls.get())
        granted.set(true)
        search()
        assertEquals("false", out.receive().str("cached"))
        assertEquals(3, calls.get())
        search()
        assertEquals("true", out.receive().str("cached"))
    }
}
