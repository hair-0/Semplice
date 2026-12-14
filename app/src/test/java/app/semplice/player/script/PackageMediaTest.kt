package app.semplice.player.script

import app.semplice.player.plugins.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageMediaTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun bufferedAudioUsesItsContainerInsteadOfAssumingMp4() {
        val file = temporary.newFile()
        file.writeBytes(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()))
        assertEquals("webm", bufferedMediaExtension(file))
        file.writeBytes(byteArrayOf(0, 0, 0, 16) + "ftyp".encodeToByteArray())
        assertEquals("m4a", bufferedMediaExtension(file))
        file.writeBytes(byteArrayOf(0, 0))
        assertThrows(java.io.EOFException::class.java) { bufferedMediaExtension(file) }
    }

    private val original = "https://one.example.org/song".toHttpUrl()
    private val unrelated = "https://two.example.org/redirect".toHttpUrl()
    private val grants = setOf("network", "player", "downloads")

    private suspend fun PackageStore.activate(id: String, host: String, version: String = "1.0.0"): PluginAudio {
        val spec = PluginManifest(id, "Example", version, "Test", "Media test", "^1.0.0",
            capabilities = listOf("explore", "stream", "download"), permissions = grants.toList(),
            domains = listOf(host))
        val reviewed = preview(("// @semplice " + Json.encodeToString(spec) + "\n" +
            "definePlugin({home(){return {rows:[]}}})").encodeToByteArray())
        install(reviewed, grants)
        return PluginAudio(listOf(original), "", providerId = id, revision = reviewed.digest)
    }

    @Test fun aRedirectCannotBorrowAnotherInstalledPluginsNetworkPermission() = runBlocking {
        val store = PackageStore(temporary.newFolder(), PLUGIN_PUBLIC_KEY)
        val first = store.activate("first", original.host)
        val second = store.activate("second", unrelated.host)
        assertTrue(store.mediaAllowed(second, "player", unrelated))
        assertFalse(store.mediaAllowed(first, "player", unrelated))
        val seen = mutableListOf<String>()
        val client = biliMediaClient(safeNetworkClient()) { store.mediaAllowed(first, "player", it) }
            .newBuilder().addInterceptor { chain ->
                seen += chain.request().url.host
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Moved").header("Location", unrelated.toString())
                    .body("".toResponseBody()).build()
            }.build()
        assertEquals(0, client.callTimeoutMillis)
        assertTrue(client.readTimeoutMillis > 0)
        assertThrows(PluginFailure::class.java) {
            client.newCall(Request.Builder().url(original).build()).execute().close()
        }
        assertEquals(listOf(original.host), seen)
    }

    @Test fun revocationAndUpdatesInvalidateInFlightMediaOnlyForTheOriginalOwner() = runBlocking {
        val store = PackageStore(temporary.newFolder(), PLUGIN_PUBLIC_KEY)
        val owner = store.activate("first", original.host)
        val other = store.activate("second", original.host)
        assertTrue(store.mediaAllowed(owner, "downloads"))
        store.permissions("first", grants - "downloads")
        assertTrue(store.mediaAllowed(owner, "player"))
        assertFalse(store.mediaAllowed(owner, "downloads"))
        store.enable("first", false)
        assertFalse(store.mediaAllowed(owner, "player"))
        assertTrue(store.mediaAllowed(other, "downloads"))
        store.enable("first", true)
        val update = store.activate("first", original.host, "1.0.1")
        assertFalse(store.mediaAllowed(owner, "player", original))
        assertTrue(store.mediaAllowed(update, "player", original))
        store.remove("first", true)
        assertFalse(store.mediaAllowed(update, "player"))
        assertTrue(store.mediaAllowed(other, "downloads", original))
    }

    @Test fun restoringThirdPartyIdsDoesNotRequireAnActivePackage() {
        val id = "example.audio"
        val key = "plugin:$id:episode1:stereo"
        val registry = PluginSearchRegistry()
        assertTrue(registry.providerIds.isEmpty())
        assertNull(registry.providerFor(id))
        assertEquals(PluginTrackId(id, "episode1", "stereo"), onlineMediaId(key))
        assertNull(onlineMediaId("plugin:../bad:episode:part"))
        assertNull(onlineMediaId("plugin:$id:dir/file:part"))
        assertNull(onlineMediaId("plugin:$id:episode:part:trailing"))
    }
}
