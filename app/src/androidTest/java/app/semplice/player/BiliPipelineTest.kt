package app.semplice.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.PluginAudioDownloadWorker
import app.semplice.player.downloads.SharedAudio
import app.semplice.player.downloads.SharedAudioState
import app.semplice.player.playback.PluginAudioSource
import app.semplice.player.plugins.BILI_DOWNLOAD_SOURCE
import app.semplice.player.plugins.BilibiliProvider
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.biliMediaClient
import app.semplice.player.plugins.downloadKey
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class BiliPipelineTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph
    private val video = "BV1r7411p7R4"
    private val cid = "87654"

    @Test fun youtubeUsesPublicSearchVersionUntilTheSourceChangesIt() = runBlocking(Dispatchers.IO) {
        withServer { server, _, client ->
            val routes = client.newBuilder().apply { interceptors().add(0) { chain ->
                val request = chain.request()
                val path = request.url.encodedPath + request.url.encodedQuery?.let { "?$it" }.orEmpty()
                chain.proceed(request.newBuilder().url(server.url(path)).build())
            } }.build()
            val source = app.semplice.player.plugins.YouTubeProvider({ true }, routes)
            val feed = """{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
                {"itemSectionRenderer":{"contents":[{"videoRenderer":{"videoId":"eRsGyueVLvQ","title":{"simpleText":"Sintel"}}}]}}
            ]}}}}}"""
            fun html(version: String) = json("""<script>{"INNERTUBE_CLIENT_VERSION":"$version"};var ytInitialData = $feed;</script>""")
            server.enqueue(html("first"))
            assertEquals("Sintel", source.search("Sintel", 1).results.single().title)
            assertEquals("/results", server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
            server.enqueue(json(feed))
            source.search("Second", 1)
            val second = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/youtubei/v1/search", second.url.encodedPath)
            assertTrue(second.body?.utf8().orEmpty().contains("\"query\":\"Second\""))
            server.enqueue(MockResponse.Builder().code(400).build())
            server.enqueue(html("second"))
            source.search("Schema changed", 1)
            assertEquals("POST", server.takeRequest(2, TimeUnit.SECONDS)?.method)
            assertEquals("GET", server.takeRequest(2, TimeUnit.SECONDS)?.method)
            server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "9").build())
            val failure = runCatching { source.search("Limited", 1) }.exceptionOrNull() as PluginFailure
            assertEquals(9000L, failure.retryAfterMs)
            assertEquals("POST", server.takeRequest(2, TimeUnit.SECONDS)?.method)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun anonymousSearchAndPartsThenRefreshAnExpiredCdnAddress() = runBlocking(Dispatchers.IO) {
        withServer { server, provider, http ->
            server.enqueue(json("""{"code":0,"data":{"numPages":2,"result":[
                {"bvid":"$video","title":"<em>Music</em> &amp; dance","author":"QA","duration":"2:31"}]}}"""))
            val search = provider.search("纯音乐", 1)
            assertEquals(2, search.nextPage)
            assertEquals("Music & dance", search.results.single().title)
            assertEquals(151_000L, search.results.single().durationMs)
            assertEquals("纯音乐", server.takeRequest(2, TimeUnit.SECONDS)?.url?.queryParameter("keyword"))
            server.enqueue(json("""{"code":0,"data":{"v_voucher":"fixture"}}"""))
            val verify = runCatching { provider.search("纯音乐", 2) }.exceptionOrNull() as PluginFailure
            assertEquals(PluginIssue.VERIFY, verify.issue)
            assertEquals("2", server.takeRequest(2, TimeUnit.SECONDS)?.url?.queryParameter("page"))
            server.enqueue(json(viewJson()))
            val parts = provider.tracks(video)
            assertEquals(listOf(1, 2), parts.map { it.part })
            assertEquals(cid, parts[0].id.trackId)
            assertTrue(parts[1].sourceUrl.toString().endsWith("?p=2"))
            assertEquals(video, server.takeRequest(2, TimeUnit.SECONDS)?.url?.queryParameter("bvid"))

            val spec = DataSpec.Builder().setUri(Uri.parse("semplice-plugin://bilibili/$video/$cid")).build()
            val stream = PluginAudioSource(OkHttpDataSource.Factory(http).createDataSource(), { true }, provider::resolveAudio)
            server.enqueue(json(playJson(server.url("/old.m4s"))))
            server.enqueue(audioResponse())
            val size = streamBytes().size.toLong()
            assertEquals(size, stream.open(spec))
            val payload = ByteArray(12)
            assertEquals(payload.size, stream.read(payload, 0, payload.size))
            stream.close()
            server.enqueue(MockResponse.Builder().code(403).build())
            server.enqueue(json(playJson(server.url("/fresh.m4s"))))
            server.enqueue(audioResponse())
            assertEquals(size, stream.open(spec))
            stream.close()
            val requests = List(5) { requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            assertEquals(listOf("/x/player/playurl", "/old.m4s", "/old.m4s", "/x/player/playurl", "/fresh.m4s"),
                requests.map { it.url.encodedPath })
            assertEquals("https://www.bilibili.com/video/$video", requests.last().headers["Referer"])
            server.enqueue(MockResponse.Builder().code(429).build())
            val error = runCatching { provider.search("again", 2) }.exceptionOrNull() as PluginFailure
            assertEquals(PluginIssue.LIMIT, error.issue)
        }
    }

    @Test fun downloadPublishesPlayableAudioAndRemainsDeduplicated() = runBlocking(Dispatchers.IO) {
        withServer { server, provider, http ->
            val task = newTask(cid)
            val dao = graph.db.downloads()
            dao.save(task)
            try {
                graph.downloads.retireLegacyDownloads()
                assertEquals(DownloadStage.QUEUED, dao.get(task.sourceId, task.trackId)?.state)
                server.enqueue(json(playJson(server.url("/file.m4s"))))
                // Bilibili CDNs can label the requested DASH audio as video/mp4. MediaExtractor
                // still has to verify it has no video tracks before the file becomes visible.
                server.enqueue(audioResponse(mime = "video/mp4"))
                worker(task, provider, http).doWork()
                val done = requireNotNull(dao.get(task.sourceId, task.trackId))
                assertEquals(DownloadStage.COMPLETE, done.state)
                val uri = Uri.parse(requireNotNull(done.pendingUri))
                assertEquals(SharedAudioState.PUBLISHED, SharedAudio(context).ownedDownloadState(uri))
                val file = requireNotNull(graph.library.track(requireNotNull(done.trackKey)))
                assertTrue(file.available)
                val source = java.io.File.createTempFile("encoded-track", ".m4a", context.cacheDir)
                try {
                    source.writeBytes(streamBytes())
                    assertTrue(audioFrames(Uri.fromFile(source)).contentEquals(audioFrames(uri)))
                } finally { source.delete() }
                val meta = android.media.MediaMetadataRetriever()
                try {
                    meta.setDataSource(context, uri)
                    assertEquals(task.title, meta.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE))
                    assertEquals(task.artist, meta.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST))
                } finally { meta.release() }
                server.enqueue(json(viewJson()))
                val track = provider.tracks(video).first()
                repeat(2) { graph.downloads.enqueue(track) }
                assertEquals(task.token, dao.get(task.sourceId, task.trackId)?.token)
                assertEquals(3, server.requestCount)
                graph.downloads.deleteRecords(listOf(done))
                assertEquals(null, dao.get(task.sourceId, task.trackId))
                assertEquals(SharedAudioState.PUBLISHED, SharedAudio(context).ownedDownloadState(uri))
                assertEquals(file.id, graph.downloads.published(task.sourceId, task.trackId))
                graph.downloads.enqueue(track)
                assertEquals(null, dao.get(task.sourceId, task.trackId))
                assertEquals(3, server.requestCount)
                // The cleanup helper reads the saved URI from the task.
                dao.save(done)
            } finally {
                cleanup(task)
            }
        }
    }

    @Test fun canceledTransferRemovesUnpublishedFile() = runBlocking(Dispatchers.IO) {
        withServer { server, provider, http ->
            val task = newTask("87655")
            val dao = graph.db.downloads()
            dao.save(task)
            server.enqueue(json(playJson(server.url("/slow.m4s"))))
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "audio/mp4")
                .body(Buffer().write(ByteArray(128_000))).throttleBody(1024, 1, TimeUnit.SECONDS).build())
            val transfer = async { worker(task, provider, http).doWork() }
            try {
                val pending = withTimeout(8_000) {
                    var uri = dao.get(task.sourceId, task.trackId)?.pendingUri
                    while (uri == null) {
                        delay(50)
                        uri = dao.get(task.sourceId, task.trackId)?.pendingUri
                    }
                    Uri.parse(uri)
                }
                graph.downloads.deleteRecords(listOf(requireNotNull(dao.get(task.sourceId, task.trackId))))
                withTimeout(8_000) { transfer.cancelAndJoin() }
                assertEquals(null, dao.get(task.sourceId, task.trackId))
                assertEquals(SharedAudioState.MISSING, SharedAudio(context).ownedDownloadState(pending))
                assertFalse(transfer.isActive)
            } finally {
                transfer.cancelAndJoin()
                cleanup(task)
            }
        }
    }

    private fun viewJson() = """{"code":0,"data":{"title":"QA video","owner":{"name":"Test"},"pages":[
        {"page":1,"cid":$cid,"part":"Part A","duration":2},
        {"page":2,"cid":87655,"part":"Part B","duration":3}]}}"""
    private fun playJson(url: HttpUrl) = """{"code":0,"data":{"dash":{"audio":[
        {"codecs":"mp4a.40.2","bandwidth":128000,"base_url":"$url"}]}}}"""
    private fun json(value: String) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(value).build()
    private fun audioFrames(uri: Uri): ByteArray {
        val frames = android.media.MediaExtractor()
        try {
            frames.setDataSource(context, uri, null)
            frames.selectTrack(0)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val chunk = java.nio.ByteBuffer.allocate(65536)
            var count = 0
            while (frames.sampleTrackIndex >= 0) {
                chunk.clear()
                val bytes = frames.readSampleData(chunk, 0)
                check(bytes > 0)
                chunk.position(0); chunk.limit(bytes)
                digest.update(chunk); count++
                if (!frames.advance()) break
            }
            check(count > 1)
            return digest.digest()
        } finally { frames.release() }
    }

    private fun streamBytes() = instrumentation.context.assets.open("audio/qa.m4a").use { it.readBytes() }
    private fun audioResponse(mime: String = "audio/mp4") = MockResponse.Builder()
        .addHeader("Content-Type", mime).body(Buffer().write(streamBytes())).build()
    private fun newTask(id: String) = DownloadTask(BILI_DOWNLOAD_SOURCE, "$video:$id", "QA audio $id", "Test",
        "https://www.bilibili.com/video/$video", "audio/mp4", UUID.randomUUID().toString(), updatedAt = 0)

    private fun worker(task: DownloadTask, provider: BilibiliProvider, client: OkHttpClient) =
        TestListenableWorkerBuilder<PluginAudioDownloadWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: android.content.Context, workerClassName: String,
                    workerParameters: WorkerParameters): ListenableWorker =
                    PluginAudioDownloadWorker(appContext, workerParameters, provider, client)
            })
            .setInputData(workDataOf("source" to task.sourceId, "track" to task.trackId, "token" to task.token))
            .build()

    private suspend fun cleanup(task: DownloadTask) {
        graph.db.downloads().get(task.sourceId, task.trackId)?.pendingUri?.let { location ->
            val uri = Uri.parse(location)
            if (SharedAudio(context).ownedDownloadState(uri) != SharedAudioState.MISSING) {
                context.contentResolver.delete(uri, null, null)
            }
        }
        graph.db.openHelper.writableDatabase.execSQL("DELETE FROM downloads WHERE sourceId=? AND trackId=?",
            arrayOf(task.sourceId, task.trackId))
        graph.library.refreshNow()
    }

    private suspend fun withServer(block: suspend (MockWebServer, BilibiliProvider, OkHttpClient) -> Unit) {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1").build()
        val serverCert = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientCert = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverCert.sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val base = server.url("/")
            val client = OkHttpClient.Builder().sslSocketFactory(clientCert.sslSocketFactory(), clientCert.trustManager).build()
            val allowed: (HttpUrl) -> Boolean = { it.isHttps && it.host == base.host && it.port == base.port }
            block(server, BilibiliProvider(client, base, allowed), biliMediaClient(client, allowed))
        }
    }
}
