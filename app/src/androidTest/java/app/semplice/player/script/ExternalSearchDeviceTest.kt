package app.semplice.player.script

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in signed upgrade fixtures. No external packages or downloaded results ship with the player. */
@RunWith(AndroidJUnit4::class)
class ExternalSearchDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val inputs = context.cacheDir.resolve("qa-input")

    @Test fun previouslyInstalledRetiredExtensionIsInertAndRemovable(): Unit = runBlocking {
        val zip = inputs.resolve("$RETIRED_PLUGIN_ID-1.0.1.zip")
        assumeTrue(zip.isFile)
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "retired-test-").toFile()
        try {
            val pkg = parsePackage(zip, PLUGIN_PUBLIC_KEY)
            assertTrue(pkg.signed)
            val digest = zip.readBytes().packageDigest()
            val path = root.resolve(RETIRED_PLUGIN_ID).apply { mkdirs() }
            zip.copyTo(path.resolve("$digest.pkg"))
            path.resolve("install.json").writeText(buildJsonObject {
                putJsonObject("current") {
                    put("manifest", Json.encodeToJsonElement(pkg.manifest))
                    put("signed", true)
                    put("digest", digest)
                    put("grants", Json.encodeToJsonElement(pkg.manifest.permissions))
                }
                put("pinned", true)
            }.toString())
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY)
            store.awaitReady()
            val old = store.installed.value.single()
            assertTrue(old.retired)
            assertFalse(old.enabled || old.readyToRun || old.pinned)
            assertTrue(old.permissions.isEmpty())
            assertEquals("retired", runCatching { store.preview(zip.readBytes()) }.exceptionOrNull()?.message)
            assertTrue(runCatching { store.enable(RETIRED_PLUGIN_ID, true) }.isFailure)
            store.remove(RETIRED_PLUGIN_ID, clearData = true)
            assertTrue(store.installed.value.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun signedSearchUpgradesRunInsideTheIsolatedEngine(): Unit = runBlocking {
        val sources = listOf("bilibili", "youtube", "online-lyrics")
        val versions = listOf("1.0.1", "1.0.2", "1.0.3")
        assumeTrue(sources.all { id -> versions.all { inputs.resolve("$id-$it.zip").isFile } })
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "external-test-").toFile()
        try {
            val engine = ScriptEngine(context)
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY)
            store.awaitReady()
            for (id in sources) {
                val query = """{"query":"Jetpack Compose","lang":"en"}"""
                suspend fun search(status: Int, body: String, input: String = query): JsonObject {
                    val pkg = store.installed.value.single { it.manifest.id == id }
                    val json = engine.invoke(store.source(id), "search", input) { name, _ ->
                        when (name) {
                            "network.request" -> buildJsonObject { put("status", status); put("body", body) }.toString()
                            "storage.get", "storage.set" -> throw MissingPluginAccess("storage")
                            else -> error("Unexpected host call $name")
                        }
                    }
                    return legacySearchResponse(id, pkg.manifest.version, pkg.signed, "search",
                        Json.parseToJsonElement(input).jsonObject, Json.parseToJsonElement(json)).jsonObject
                }
                for (version in versions) {
                    val preview = store.preview(inputs.resolve("$id-$version.zip").readBytes())
                    assertTrue(preview.signed)
                    assertEquals(version, preview.manifest.version)
                    store.install(preview, preview.manifest.permissions.toSet() - "storage", engine::validate)
                    if (id != "online-lyrics" && version == "1.0.1") {
                        val legacy = search(412, "")
                        assertEquals("Jetpack Compose", legacy.str("queryValue"))
                        assertTrue(legacy.array("rows").isEmpty())
                        assertEquals("search", legacy.array("actions").single().jsonObject.str("method"))
                        assertFalse("Error" in legacy.str("message"))
                    }
                }
                val installed = store.installed.value.single { it.manifest.id == id }
                assertEquals(versions.last(), installed.manifest.version)
                assertTrue(installed.readyToRun && installed.canRollback)
                assertFalse("storage" in installed.permissions)
                if (id == "online-lyrics") continue
                val failed = search(412, "")
                assertEquals("Jetpack Compose", failed.str("queryValue"))
                assertTrue(failed.array("rows").isEmpty())
                val retry = failed.array("actions").single().jsonObject
                assertEquals("search", retry.str("method"))
                val demo = """{"videoRenderer":{"videoId":"QaAudio0001","title":{"simpleText":"Demo"}}}"""
                val next = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"next"}}}}"""
                val first = if (id == "bilibili")
                    """{"code":0,"data":{"result":[{"bvid":"BV1r7411p7R4","title":"Demo"}],"numResults":21}}"""
                else """"INNERTUBE_CLIENT_VERSION":"1.0";window["ytInitialData"]={"contents":{"richGridRenderer":{"contents":[$demo,$next]}}}"""
                val rows = search(200, first, retry.toString()).array("rows")
                assertEquals(id, 2, rows.size)
                assertEquals("Demo", rows.first().jsonObject.str("title"))
                assertEquals("search", rows.last().jsonObject.str("method"))
                val second = if (id == "bilibili") first.replace("Demo", "Second")
                else """{"onResponseReceivedCommands":[{"appendContinuationItemsAction":{"continuationItems":[$demo]}}]}"""
                    .replace("Demo", "Second")
                val page = search(200, second, rows.last().toString())
                assertEquals("Second", page.array("rows").single().jsonObject.str("title"))
                val snapshot = inputs.resolve("search-youtube.data")
                if (id == "youtube" && snapshot.isFile) {
                    val data = search(200, snapshot.readText())
                    assertTrue(data.array("rows").any { it.jsonObject.str("method") == "detail" })
                }
            }
        } finally { root.deleteRecursively() }
    }
}
