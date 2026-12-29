package app.semplice.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.semplice.player.downloads.*
import app.semplice.player.playback.PluginAudioSource
import app.semplice.player.playback.asMediaItem
import app.semplice.player.plugins.*
import app.semplice.player.script.*
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** All media comes from the synthetic seven-second instrumentation recording. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PluginMediaDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph
    private fun bytes(asset: String) = instrumentation.context.assets.open("audio/$asset").use { it.readBytes() }

    private suspend fun https(block: suspend (MockWebServer, OkHttpClient) -> Unit) {
        val certificate = HeldCertificate.Builder().commonName("fixture")
            .addSubjectAlternativeName("127.0.0.1").addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            block(server, client)
        }
    }

    private fun segment(body: ByteArray, start: Int, end: Int) = MockResponse.Builder().code(206)
        .setHeader("Content-Type", "audio/mp4").setHeader("ETag", "\"qa\"")
        .setHeader("Content-Range", "bytes $start-$end/${body.size}")
        .body(Buffer().write(body.copyOfRange(start, end + 1))).build()

    @Test fun playbackRefreshesOnceSeeksAndStopsOnRevocation(): Unit = runBlocking {
        val body = bytes("qa.m4a")
        https { server, client ->
            server.enqueue(MockResponse.Builder().code(410).build())
            server.enqueue(segment(body, 32, body.lastIndex))
            server.enqueue(segment(body, 128, body.lastIndex))
            var count = 0
            var allowed = true
            val source = PluginAudioSource(
                httpFor = { OkHttpDataSource.Factory(client).createDataSource() },
                enabled = { true }, allowed = { allowed },
                resolve = { id -> PluginAudio(listOf(server.url("/media/${++count}")), "", providerId = id.providerId) },
            )
            val uri = Uri.parse("semplice-plugin://youtube/QaAudio0001/QaAudio0001")
            val buffer = ByteArray(64)
            for (offset in listOf(32, 128)) {
                try {
                    source.open(DataSpec.Builder().setUri(uri).setPosition(offset.toLong()).build())
                    val size = source.read(buffer, 0, buffer.size)
                    assertTrue(size > 0)
                    assertArrayEquals(body.copyOfRange(offset, offset + size), buffer.copyOf(size))
                    if (offset == 128) {
                        allowed = false
                        assertThrows(PluginFailure::class.java) { source.read(buffer, 0, buffer.size) }
                    }
                } finally { source.close() }
            }
            assertEquals(2, count)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun aSeekUsesOnlyThePreviouslyOpenedRenditionAfterRefresh(): Unit = runBlocking {
        val body = bytes("qa.m4a")
        https { server, client ->
            server.enqueue(segment(body, 0, body.lastIndex))
            server.enqueue(MockResponse.Builder().code(410).build())
            server.enqueue(segment(body, 64, body.lastIndex))
            server.enqueue(MockResponse.Builder().code(410).build())
            server.enqueue(segment(body, 128, body.lastIndex))
            var count = 0
            val source = PluginAudioSource(
                httpFor = { OkHttpDataSource.Factory(client).createDataSource() },
                enabled = { true }, allowed = { true },
                resolve = { id ->
                    val urls = when (++count) {
                        1 -> listOf(server.url("/initial?itag=140"))
                        2 -> listOf(server.url("/wrong?itag=251"), server.url("/mirror?itag=140"))
                        else -> listOf(server.url("/wrong?itag=251"))
                    }
                    PluginAudio(urls, "", providerId = id.providerId)
                },
            )
            fun open(offset: Int) {
                val spec = DataSpec.Builder().setUri(Uri.parse("semplice-plugin://youtube/QaAudio0001/QaAudio0001"))
                    .setPosition(offset.toLong()).build()
                try {
                    source.open(spec)
                    val buffer = ByteArray(1)
                    assertEquals(1, source.read(buffer, 0, 1))
                    assertEquals(body[offset], buffer[0])
                } finally { source.close() }
            }
            open(0)
            open(64)
            assertEquals(PluginIssue.UNAVAILABLE, assertThrows(PluginFailure::class.java) { open(128) }.issue)
            assertEquals(3, count)
            assertEquals(4, server.requestCount)
            val requests = List(4) { server.takeRequest() }
            assertEquals(listOf("/initial", "/initial", "/mirror", "/mirror"), requests.map { it.url.encodedPath })
            assertEquals("bytes=64-", requests[2].headers["Range"])
        }
    }

    private fun worker(task: DownloadTask, provider: PluginSearchProvider, client: OkHttpClient) =
        TestListenableWorkerBuilder<PluginAudioDownloadWorker>(context)
            .setInputData(workDataOf("source" to task.sourceId, "track" to task.trackId, "token" to task.token))
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters):
                    ListenableWorker? = if (workerClassName == PluginAudioDownloadWorker::class.java.name)
                        PluginAudioDownloadWorker(appContext, workerParameters, provider, client) else null
            }).build()

    @Test fun bothPluginWorkersRetryMirrorsPublishOnceAndPlayWithoutServer(): Unit = runBlocking {
        val body = bytes("qa.m4a")
        for (id in listOf("bilibili", "youtube")) {
            val seed = UUID.randomUUID().toString().replace("-", "")
            val track = if (id == "bilibili") "BV${seed.take(10)}:1001" else "${seed.take(11)}:${seed.take(11)}"
            val task = DownloadTask("plugin:$id", track, "QA $id $seed", "Fixture", "https://example.org/demo",
                "audio/mp4", seed, updatedAt = System.currentTimeMillis(), sourceCover = false)
            val dao = graph.db.downloads()
            dao.save(task)
            try {
                https { server, client ->
                    server.enqueue(MockResponse.Builder().code(503).build())
                    server.enqueue(segment(body, 0, 999))
                    server.enqueue(segment(body, 1000, body.lastIndex))
                    val provider = object : PluginSearchProvider {
                        override val providerId = id
                        override suspend fun tracks(sourceId: String): List<PluginTrack> = error("no metadata needed")
                        override suspend fun search(keyword: String, page: Int): PluginSearchPage = error("no search needed")
                        override suspend fun resolveAudio(id: PluginTrackId) = PluginAudio(
                            listOf(server.url("/first?itag=140"), server.url("/second?itag=140")),
                            task.url, providerId = providerId)
                    }
                    repeat(2) { worker(task, provider, client).doWork() }
                    val saved = checkNotNull(dao.get(task.sourceId, track))
                    assertEquals(saved.error, DownloadStage.COMPLETE, saved.state)
                    assertEquals(3, server.requestCount)
                    server.takeRequest()
                    server.takeRequest()
                    val resumed = server.takeRequest()
                    assertEquals("bytes=1000-", resumed.headers["Range"])
                    assertEquals("\"qa\"", resumed.headers["If-Range"])
                }
                val key = checkNotNull(graph.downloads.published(task.sourceId, track))
                val song = graph.library.availableByIds(listOf(key)).getValue(key)
                assertEquals(task.title, song.title)
                lateinit var player: ExoPlayer
                instrumentation.runOnMainSync {
                    player = ExoPlayer.Builder(context).build()
                    player.setMediaItem(song.asMediaItem())
                    player.prepare()
                    player.play()
                }
                try {
                    var heard = false
                    withTimeout(45_000) {
                        while (!heard) {
                            delay(250)
                            instrumentation.runOnMainSync { heard = player.currentPosition > 250L }
                        }
                    }
                } finally { instrumentation.runOnMainSync { player.release() } }
            } finally {
                dao.get(task.sourceId, track)?.pendingUri?.let { context.contentResolver.delete(Uri.parse(it), null, null) }
                dao.deleteRecord(task.token)
                graph.library.refreshNow()
            }
        }
    }

    /** Opt in by providing the release-signed packages in cache/qa-input. No private code is bundled. */
    @Test fun releaseScriptsResolveMirrorsAndAssembleOneSyntheticSegment(): Unit = runBlocking {
        val inputs = context.cacheDir.resolve("qa-input")
        val ids = listOf("bilibili", "youtube")
        assumeTrue(ids.all { inputs.resolve("$it-1.0.3.zip").isFile })
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "audio-test-").toFile()
        try {
            val engine = ScriptEngine(context)
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY)
            store.awaitReady()
            for (id in ids) {
                val preview = store.preview(inputs.resolve("$id-1.0.3.zip").readBytes())
                assertTrue(preview.signed)
                assertEquals(id, preview.manifest.id)
                assertEquals("1.0.3", preview.manifest.version)
                store.install(preview, preview.manifest.permissions.toSet(), engine::validate)
                val script = store.source(id)
                val params = if (id == "bilibili") """{"sourceId":"BV1r7411p7R4","trackId":"123"}"""
                    else """{"sourceId":"QaAudio0001","trackId":"QaAudio0001"}"""
                val denied = runCatching {
                    engine.invoke(script, "resolveAudio", params) { _, _ -> """{"status":412,"body":""}""" }
                }.exceptionOrNull()
                assertEquals(PluginIssue.VERIFY, mediaFailure(denied as Exception))
                val received = ByteArrayOutputStream()
                var stage = "start"
                val result = runCatching { engine.invoke(script, "resolveAudio", params) { name, raw ->
                    val input = parseScriptJson(raw).jsonObject
                    when (name) {
                        "network.request" -> {
                            val target = pluginNetworkUrl(input.str("url"), preview.manifest.domains)
                            stage = if (input.str("base64") == "true") "binary" else "metadata"
                            assertTrue(sourceLookup(id, true, input.str("method").ifEmpty { "GET" }, target))
                            val body = when {
                                id == "bilibili" -> """{"code":0,"data":{"dash":{"audio":[null,{"codecs":"mp4a.40.2","backupUrl":["https://qa.bilivideo.cn:4483/qa.m4s"]}]}}}"""
                                input.str("base64") == "true" -> Base64.getEncoder().encodeToString(bytes("qa-audio.ump"))
                                else -> """"INNERTUBE_CLIENT_VERSION":"1.0";var ytInitialPlayerResponse={"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"QaAudio0001"},"streamingData":{"adaptiveFormats":[{"itag":140,"lastModified":"1","mimeType":"audio/mp4","audioChannels":2}],"serverAbrStreamingUrl":"https://qa.googlevideo.com/videoplayback"},"playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"AA=="}}}}"""
                            }
                            buildJsonObject { put("status", 200); put("body", body) }.toString()
                        }
                        "downloads.append" -> {
                            stage = "append"
                            received.write(Base64.getDecoder().decode(input.str("base64")))
                            "true"
                        }
                        else -> error("Unexpected call $name")
                    }
                } }.getOrElse { throw AssertionError("$id $stage, ${received.size()} bytes appended", it) }
                val audio = parseScriptJson(result).jsonObject
                if (id == "bilibili") {
                    val mirror = mediaCandidates(audio.array("urls"), preview.manifest.domains).single()
                    assertTrue(publisherMedia(id, mirror))
                } else {
                    assertEquals("true", audio.str("buffered"))
                    assertArrayEquals(bytes("qa.m4a"), received.toByteArray())
                }
            }
        } finally { root.deleteRecursively() }
    }
}
