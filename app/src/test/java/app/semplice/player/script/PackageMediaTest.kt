package app.semplice.player.script

import app.semplice.player.playback.resumeCandidates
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

    @Test fun seekRefreshRequiresTheSamePublisherRevisionAndEncoding() {
        val path = "https://cdn.googlevideo.com/videoplayback?itag=140&lmt=12&clen=80"
        val yt = PluginAudio(listOf("$path&expire=1".toHttpUrl()), "", providerId = "youtube", revision = "a")
        val mirror = "$path&expire=2".toHttpUrl()
        val refreshed = yt.copy(urls = listOf(
            path.replace("140", "251").toHttpUrl(), path.replace("lmt=12", "lmt=13").toHttpUrl(),
            path.replace("clen=80", "clen=81").toHttpUrl(), "$path&itag=251".toHttpUrl(), mirror))
        assertEquals(listOf(mirror), refreshed.resumeCandidates(yt))
        assertTrue(refreshed.copy(revision = "b").resumeCandidates(yt).isEmpty())
        assertTrue(refreshed.copy(providerId = "bilibili").resumeCandidates(yt).isEmpty())
        assertTrue(refreshed.copy(localAudio = temporary.newFile()).resumeCandidates(yt).isEmpty())
        assertTrue(refreshed.resumeCandidates(yt.copy(urls = listOf(original))).isEmpty())

        val bili = PluginAudio(listOf("https://one.bilivideo.com/a/123.m4s?deadline=1".toHttpUrl()),
            "", providerId = "bilibili")
        val backup = "https://two.bilivideo.cn:4483/a/123.m4s?deadline=2".toHttpUrl()
        val changed = backup.newBuilder().encodedPath("/b/123.m4s").build()
        assertEquals(listOf(backup), bili.copy(urls = listOf(changed, backup)).resumeCandidates(bili))
    }

    @Test fun invalidOrDuplicateCandidatesCannotHideValidMirrors() {
        val candidates = Json.parseToJsonElement("""[null,{},"http://one.example.org/a","https://two.example.org/b",
            "not a url","$original","$original","https://one.example.org/backup",
            "https://one.example.org/third","https://one.example.org/last"]""") as kotlinx.serialization.json.JsonArray
        assertEquals(listOf("/song", "/backup", "/third"),
            mediaCandidates(candidates, listOf(original.host)).map { it.encodedPath })
    }

    @Test fun resolverFailuresAndHttpDenialsMapToFixedCategories() {
        for ((reason, status) in listOf("LOGIN_REQUIRED" to 401, "RESTRICTED" to 403, "VERIFY" to 412,
            "LIMIT" to 429, "REGION" to 451)) {
            assertEquals(mediaDenial(status), mediaFailure(IllegalStateException("Error: $reason")))
        }
        assertEquals(PluginIssue.TIMEOUT, mediaFailure(java.net.SocketTimeoutException()))
        assertEquals(PluginIssue.NETWORK, mediaFailure(IllegalStateException("Error: dns")))
        assertEquals(PluginIssue.PROTOCOL, mediaFailure(IllegalStateException("Error: WRONG_TRACK")))
        assertEquals(PluginIssue.UNAVAILABLE, mediaFailure(IllegalStateException("https://private.example.org/?auth=secret")))
        assertFalse(expiredMedia("https://host.example.org/audio?deadline=1".toHttpUrl(), 2000))
        assertTrue(expiredMedia("https://host.bilivideo.com/audio?deadline=1".toHttpUrl(), 2000))
        assertTrue(expiredMedia("https://host.googlevideo.com/videoplayback?expire=1".toHttpUrl(), 2000))
    }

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
