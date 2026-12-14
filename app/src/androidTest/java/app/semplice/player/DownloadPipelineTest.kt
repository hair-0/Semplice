package app.semplice.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import androidx.paging.PagingSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.semplice.player.downloads.AudioDownloadWorker
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.SharedAudio
import app.semplice.player.downloads.SharedAudioState
import app.semplice.player.library.Track
import app.semplice.player.playback.asMediaItem
import app.semplice.player.sources.CatalogItem
import app.semplice.player.sources.AudioType
import app.semplice.player.sources.SourceManifestParser
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real HTTPS I/O and Android storage without depending on access to the public CDN. */
@RunWith(AndroidJUnit4::class)
class DownloadPipelineTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph

    @Test fun productionWorkerDoesNotRunAndUpgradePreservesPublishedMedia(): Unit = runBlocking {
        val dao = graph.db.downloads()
        val audio = SharedAudio(context)
        val source = "qa-upgrade-" + UUID.randomUUID().toString()
        val task = DownloadTask(
            source, "qa-queued", "Semplice QA upgrade", "", "https://example.invalid/unused.wav", "audio/wav",
            UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis(),
        )
        val pending = audio.reserve(task.copy(title = "Semplice QA pending ${task.token}"), AudioType.WAV)
        val published = audio.reserve(task.copy(title = "Semplice QA published ${task.token}"), AudioType.WAV)
        try {
            assertNotEquals(pending, published)
            audio.open(published).use { sink ->
                instrumentation.context.assets.open("audio/qa.wav").use { it.copyTo(sink) }
            }
            audio.publish(published)
            dao.save(task)
            dao.save(task.copy(trackId = "qa-pending", token = UUID.randomUUID().toString(),
                stage = DownloadStage.DOWNLOADING.name, pendingUri = pending.toString()))
            dao.save(task.copy(trackId = "qa-published", token = UUID.randomUUID().toString(),
                stage = DownloadStage.FINISHING.name, pendingUri = published.toString()))
            val worker = TestListenableWorkerBuilder<AudioDownloadWorker>(context)
                .setInputData(workDataOf("source" to source, "track" to task.trackId, "token" to task.token))
                .build()
            worker.doWork()
            assertEquals(DownloadStage.QUEUED, dao.get(source, task.trackId)?.state)

            repeat(2) { graph.downloads.retireLegacyDownloads() }
            assertEquals(DownloadStage.CANCELLED, dao.get(source, task.trackId)?.state)
            assertEquals(DownloadStage.CANCELLED, dao.get(source, "qa-pending")?.state)
            assertEquals(SharedAudioState.MISSING, audio.ownedDownloadState(pending))
            assertEquals(SharedAudioState.PUBLISHED, audio.state(published))
            val recovered = checkNotNull(dao.get(source, "qa-published"))
            assertEquals(DownloadStage.COMPLETE, recovered.state)
            assertNotNull(graph.library.availableByIds(listOf(checkNotNull(recovered.trackKey)))[recovered.trackKey])
        } finally {
            audio.deleteOwnedPendingDownload(pending)
            if (audio.ownedDownloadState(published) != SharedAudioState.MISSING) {
                context.contentResolver.delete(published, null, null)
            }
            graph.library.refreshNow()
        }
    }

    @Test fun queuesCancelsRetriesPublishesAndPlaysOffline(): Unit = runBlocking {
        val cert = HeldCertificate.Builder()
            .commonName("Semplice instrumentation").addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val testClient = graph.http.newBuilder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val config = Configuration.Builder().setWorkerFactory(object : WorkerFactory() {
            override fun createWorker(
                appContext: Context, workerClassName: String, workerParameters: WorkerParameters,
            ): ListenableWorker? = if (workerClassName == AudioDownloadWorker::class.java.name) {
                AudioDownloadWorker(appContext, workerParameters, testClient)
            } else null
        }).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context, config, WorkManagerTestInitHelper.ExecutorsMode.PRESERVE_EXECUTORS,
        )

        val bytes = instrumentation.context.assets.open("audio/cc0-emotional-piano.wav").use { it.readBytes() }
        assertEquals(2_822_444, bytes.size)
        val sourceId = "qa-" + UUID.randomUUID().toString()
        var saved: Uri? = null
        try {
            setOffline(true)
            waitForOffline()
            val local = MockWebServer().use { server ->
                server.useHttps(serverTls.sslSocketFactory())
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                server.enqueue(MockResponse.Builder().code(429).body("Too many requests").build())
                server.enqueue(MockResponse.Builder().code(200)
                    .setHeader("Content-Type", "audio/x-wav").body(Buffer().write(bytes)).build())

                val demo = instrumentation.context.assets.open("example-source.json").bufferedReader().use {
                    SourceManifestParser.parse(it.readText())
                }
                val fixture = SourceManifestParser.parse(Json.encodeToString(demo.copy(
                    id = sourceId, tracks = demo.tracks.map { it.copy(downloadUrl = server.url("/audio.wav").toString()) },
                )))
                graph.catalog.install(fixture)
                val load = graph.db.catalog().search(fixture.id, "%Emotional Piano%").load(
                    PagingSource.LoadParams.Refresh(key = null, loadSize = 5, placeholdersEnabled = false),
                )
                val item = (load as PagingSource.LoadResult.Page<Int, CatalogItem>).data.single()

                graph.downloads.enqueue(item)
                val queued = await(item) { it == DownloadStage.QUEUED }
                graph.downloads.cancel(queued)
                val cancelled = await(item) { it == DownloadStage.CANCELLED }
                assertNull(cancelled.pendingUri)
                assertEquals(0, server.requestCount)

                graph.downloads.retry(cancelled)
                allowWorker(await(item) { it == DownloadStage.QUEUED })
                val throttled = await(item) { it == DownloadStage.FAILED }
                assertEquals(DownloadError.RATE_LIMITED.name, throttled.error)
                assertNull(throttled.pendingUri)

                graph.downloads.retry(throttled)
                allowWorker(await(item) { it == DownloadStage.QUEUED })
                val finished = await(item) { it == DownloadStage.COMPLETE || it == DownloadStage.FAILED }
                assertEquals(finished.error, DownloadStage.COMPLETE, finished.state)
                assertEquals(bytes.size.toLong(), finished.received)
                saved = Uri.parse(checkNotNull(finished.pendingUri))
                val key = checkNotNull(finished.trackKey)
                graph.downloads.enqueue(item)
                assertEquals(finished.token, graph.db.downloads().get(item.sourceId, item.id)?.token)
                assertEquals(2, server.requestCount)
                graph.catalog.remove(fixture.id)
                graph.library.availableByIds(listOf(key)).getValue(key)
            }
            playLocally(local)
            Log.i("SempliceQA", "Test HTTPS download, 429 handling, retry and offline playback passed")
        } finally {
            graph.catalog.remove(sourceId)
            if (InstrumentationRegistry.getArguments().getString("keepDemo") != "true") {
                saved?.let { context.contentResolver.delete(it, null, null) }
                graph.library.refreshNow()
            }
            setOffline(false)
        }
    }

    private fun allowWorker(task: DownloadTask) {
        val id = WorkManager.getInstance(context).getWorkInfosByTag(task.token).get(25, TimeUnit.SECONDS).single().id
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(id)
    }

    private suspend fun await(item: CatalogItem, done: (DownloadStage) -> Boolean): DownloadTask = withTimeout(80_000) {
        var task = graph.db.downloads().get(item.sourceId, item.id)
        while (task == null || !done(task.state)) {
            delay(300)
            task = graph.db.downloads().get(item.sourceId, item.id)
        }
        task
    }

    private suspend fun playLocally(track: Track) {
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            player.setMediaItem(track.asMediaItem())
            player.prepare()
            player.play()
        }
        try {
            withTimeout(45_000) {
                var position = 0L
                while (position < 300) {
                    delay(400)
                    instrumentation.runOnMainSync {
                        if (player.isPlaying) position = player.currentPosition
                    }
                }
                assertTrue(position >= 300)
            }
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    private fun setOffline(enabled: Boolean) {
        val mode = if (enabled) "disable" else "enable"
        if (Build.VERSION.SDK_INT >= 30) {
            shell("cmd connectivity airplane-mode " + if (enabled) "enable" else "disable")
        }
        shell("svc wifi $mode")
        shell("svc data $mode")
    }

    private suspend fun waitForOffline() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        withTimeout(65_000) { while (connectivity.activeNetwork != null) delay(300) }
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }
    }
}
