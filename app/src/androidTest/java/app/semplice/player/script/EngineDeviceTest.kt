package app.semplice.player.script

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineDeviceTest {
    private val engine = ScriptEngine(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test fun textDecoderOnlyReadsTheSelectedBinaryField() = runBlocking {
        val source = """
            definePlugin({run() {
              const decoder = new TextDecoder();
              const bytes = new TextEncoder().encode('left|QaAudio0001|right');
              return [decoder.decode(bytes.subarray(5, 16)), decoder.decode(bytes.subarray(0,4)),
                decoder.decode(bytes.subarray(3,3)), decoder.decode(new DataView(bytes.buffer, 17, 5))];
            }});
        """.trimIndent()
        val fields = engine.invoke(source, "run", "{}") { _, _ -> error("Unexpected call") }
        assertEquals("""["QaAudio0001","left","","right"]""", fields)
    }

    @Test fun isolationCodecAndLargeRpc() = runBlocking {
        val source = """
            definePlugin({async run(input) {
              if (typeof eval !== 'undefined' || typeof Function !== 'undefined' || (()=>{}).constructor) {
                throw Error('Dynamic script evaluation available');
              }
              const out = new TextDecoder().decode(new TextEncoder().encode(input.title));
              const binary = btoa(atob("AP8="));
              const result = await semplice.network.request({url: "https://example.invalid"});
              return [out, binary, result.length, typeof java, typeof require, typeof fetch];
            }});
        """.trimIndent()
        engine.validate(source)
        val size = 2_200_000
        val result = engine.invoke(source, "run", """{"title":"夜曲 🎶"}""") { name, args ->
            assertEquals("network.request", name)
            assertEquals("""{"url":"https://example.invalid"}""", args)
            "\"" + "a".repeat(size) + "\""
        }
        assertEquals("""["夜曲 🎶","AP8=",2200000,"undefined","undefined","undefined"]""", result)
    }

    @Test fun invalidScriptsAndUnboundedLoopsDoNotBreakTheNextInvocation() = runBlocking {
        for (source in listOf("definePlugin({})", "while (true) {}", "const invalid = ,")) {
            val failure = runCatching { engine.validate(source) }.exceptionOrNull()
            assertTrue(failure.toString(), failure is IllegalStateException)
        }
        val code = "definePlugin({ main() { return 'ok' } })"
        assertEquals("\"ok\"", engine.invoke(code, "main", "null") { _, _ -> error("Unexpected host call") })
    }

    @Test fun handledNetworkFailureDoesNotHideAggregateError() = runBlocking {
        val code = """definePlugin({async run() {
            try { await semplice.network.request({}); } catch (_) {}
            throw Error("SOURCES_UNAVAILABLE");
        }})"""
        val failure = runCatching {
            engine.invoke(code, "run", "{}") { _, _ -> throw java.net.UnknownHostException("address") }
        }.exceptionOrNull()
        assertTrue(failure.toString(), failure?.message?.contains("SOURCES_UNAVAILABLE") == true)
    }

    @Test fun signedLibraryUsesIndependentCatalogResultsWithoutListingLocalTracksOrCallingAModel() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "catalog-test-").toFile()
        try {
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY, context.contentResolver, context.assets::open)
            store.awaitReady()
            val id = "ai-library"
            store.permissions(id, setOf("storage", "library", "network"))
            val source = store.source(id)
            val song = """{"id":"test","title":"海浪","artist":"示例","album":"A","durationMs":64000}"""
            val form = """{"lang":"zh","features":{"catalog":true},"track":$song,"data":{}}"""
            val home = Json.parseToJsonElement(engine.invoke(source, "home", form) { name, _ ->
                when (name) {
                    "storage.get" -> "null"
                    "library.get" -> song
                    else -> error("Unexpected call on home: $name")
                }
            }).jsonObject
            assertTrue(home.array("rows").isEmpty())
            assertEquals("test", home.getValue("track").jsonObject.str("id"))
            val action = home.array("actions").single().jsonObject
            assertEquals("catalog", action.str("method"))
            val input = JsonObject(Json.parseToJsonElement(form).jsonObject + ("data" to action.getValue("data")))
            // Intercept the transport at the HTTP boundary so the real URL checks, retries,
            // response limits and isolated script bridge all run without contacting a service.
            val attempts = AtomicInteger()
            val requests = ConcurrentLinkedQueue<String>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val host = request.url.host
                requests.add(request.method + " " + host)
                val result = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                val apple = """{"results":[{"trackId":7,"trackName":"海浪","artistName":"示例","collectionName":"B"}]}"""
                when (host) {
                    "itunes.apple.com" -> if (attempts.incrementAndGet() == 1)
                        result.code(503).body("".toResponseBody()).build()
                    else result.code(200).body(apple.toResponseBody()).build()
                    "musicbrainz.org" -> throw UnknownHostException("address")
                    else -> result.code(429).header("Retry-After", "60").body("".toResponseBody()).build()
                }
            }.build()
            val catalog = CatalogTransport(http) { CatalogRoute(null) { true } }
            val domains = store.installed.value.single { it.manifest.id == id }.manifest.domains
            val comparison = Json.parseToJsonElement(engine.invoke(source, "catalog", input.toString()) { name, args ->
                assertEquals("network.catalog", name)
                val urls = Json.parseToJsonElement(args).jsonObject.array("urls")
                assertEquals(3, urls.size)
                assertTrue(urls.all { it.jsonPrimitive.content.startsWith("https://") })
                catalog.search(Json.parseToJsonElement(args).jsonObject, domains) { true }.toString()
            }).jsonObject
            assertEquals(listOf("GET api.deezer.com", "GET itunes.apple.com", "GET itunes.apple.com",
                "GET musicbrainz.org"), requests.sorted())
            assertTrue(comparison.str("message").contains("部分来源"))
            assertTrue(comparison.str("message").contains("代理或 DNS"))
            assertTrue(comparison.str("message").contains("访问频繁"))
            assertTrue(comparison.array("actions").any { it.jsonObject.str("method") == "save" })
            assertTrue(comparison.array("rows").none { it.jsonObject.str("method") == "prepare" })
        } finally { root.deleteRecursively() }
    }

    @Test fun cancellationDuringHostCallCleansUpTheProcess() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = launch {
            engine.invoke("definePlugin({main(){return semplice.ui.ask()}})", "main", "null") { _, _ ->
                started.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(50_000) { started.await() }
        withTimeout(10_000) { job.cancelAndJoin() }
        engine.validate("definePlugin({main(){return true}})")
    }
}
