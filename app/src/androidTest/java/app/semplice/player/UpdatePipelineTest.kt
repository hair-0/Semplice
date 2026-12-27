package app.semplice.player

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.updates.AppUpdateCoordinator
import app.semplice.player.updates.GitHubReleases
import app.semplice.player.updates.InstalledVersion
import app.semplice.player.updates.StagedUpdate
import app.semplice.player.updates.UpdateArchiveVerifier
import app.semplice.player.updates.UpdateFailure
import app.semplice.player.updates.UpdateFiles
import app.semplice.player.updates.UpdateIssue
import app.semplice.player.updates.UpdateState
import app.semplice.player.updates.sha256
import java.io.File
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.BufferedSink
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdatePipelineTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val currentVersion = checkNotNull(InstalledVersion.parse(BuildConfig.VERSION_NAME)).number
    private val next = currentVersion.copy(patch = currentVersion.patch + 1).toString()
    private val asset = "Semplice-$next.apk"

    @Test fun waitsForManualCheckAndRejectsAnIncorrectHash() = runBlocking {
        testUpdate { mock, updates, directory ->
            updates.await { it == UpdateState.Idle }
            assertEquals(0, mock.requestCount)
            val bytes = "not an APK"
            mock.enqueue(manifest(mock, bytes.toByteArray().size.toLong(), "00".repeat(32)))
            mock.enqueue(MockResponse.Builder().body(bytes).build())
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it is UpdateState.Available }
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.BAD_APK }
            assertFalse(UpdateFiles(directory).apk.exists())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
            assertEquals(2, mock.requestCount)
        }
    }

    @Test fun interruptedConnectionAndCanceledDownloadCanBeRetried() = runBlocking {
        testUpdate { mock, updates, directory ->
            updates.await { it == UpdateState.Idle }
            mock.enqueue(MockResponse.Builder().code(503).build())
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it == UpdateState.Failed(UpdateIssue.NETWORK) }

            val bytes = "a".repeat(64 * 1024)
            mock.enqueue(manifest(mock, bytes.length.toLong(), "00".repeat(32)))
            mock.enqueue(MockResponse.Builder().body(bytes).throttleBody(64, 1, TimeUnit.SECONDS).build())
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it is UpdateState.Available }
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Downloading }
            checkNotNull(mock.takeRequest(10, TimeUnit.SECONDS))
            checkNotNull(mock.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/$asset", checkNotNull(mock.takeRequest(10, TimeUnit.SECONDS)).url.encodedPath)
            withContext(Dispatchers.Main) { updates.cancelDownload() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.DOWNLOAD_CANCELED }
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun expiredInstallerDoesNotBlockAnotherReleaseCheck() = runBlocking {
        val directory = File(context.cacheDir, "qa-updates-" + UUID.randomUUID())
        val files = UpdateFiles(directory)
        val bytes = files.temporary(3).apply { writeText("APK") }
        val record = StagedUpdate(next, BuildConfig.VERSION_CODE + 1L, bytes.length(), bytes.sha256())
        files.promote(bytes, record.copy(sessionId = Int.MAX_VALUE))
        testUpdate(directory) { mock, updates, _ ->
            val recovered = updates.await { it is UpdateState.Ready }
            assertEquals(UpdateState.Ready(record), recovered)
            assertEquals(record, files.recover(BuildConfig.VERSION_CODE.toLong()))
            mock.enqueue(manifest(mock, record.size, record.sha256))
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it is UpdateState.Ready }
            assertEquals(1, mock.requestCount)
            assertTrue(files.apk.isFile)
        }
    }

    @Test fun refusesToReinstallTheSameSignedApkEvenWhenItsHashMatches() {
        val installed = File(context.applicationInfo.sourceDir)
        val error = assertThrows(UpdateFailure::class.java) {
            UpdateArchiveVerifier(context).verify(installed, BuildConfig.VERSION_NAME, installed.length(), installed.sha256())
        }
        assertEquals(UpdateIssue.BAD_APK, error.issue)
    }

    /**
     * Supply qa-update-fixture.apk (next patch, next versionCode, same debug signer) in filesDir.
     * The host drives Android's installer after this test, since self-updating kills instrumentation.
     */
    @Test fun stageMockReleaseForRealSystemInstaller() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("prepareInstallFixture") == "true")
        val fixture = File(context.filesDir, "qa-update-fixture.apk")
        assertTrue("A higher-version APK signed by the same debug key is required", fixture.isFile)
        val stage = File(context.filesDir, "app-updates")
        val digest = fixture.sha256()
        testUpdate(stage, keep = true) { mock, updates, directory ->
            val initial = updates.await { it != UpdateState.Loading }
            if (initial is UpdateState.Ready) {
                withContext(Dispatchers.Main) { updates.discardDownload() }
                updates.await { it == UpdateState.Idle }
            }
            mock.enqueue(manifest(mock, fixture.length(), digest))
            mock.enqueue(MockResponse.Builder().code(302).addHeader("Location", mock.url("/cdn").toString()).build())
            mock.enqueue(MockResponse.Builder().body(object : MockResponseBody {
                override val contentLength get() = fixture.length()
                override fun writeTo(sink: BufferedSink) { fixture.source().use { sink.writeAll(it) } }
            }).build())
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it is UpdateState.Available }
            withContext(Dispatchers.Main) { updates.download() }
            val ready = updates.await { it is UpdateState.Ready || it is UpdateState.Available && it.issue != null }
            assertTrue("Failed to prepare the signed APK: $ready", ready is UpdateState.Ready)
            ready as UpdateState.Ready
            assertEquals(BuildConfig.VERSION_CODE.toLong() + 1, ready.update.versionCode)
            assertEquals(digest, UpdateFiles(directory).apk.sha256())
            assertEquals(3, mock.requestCount)
        }
    }

    private fun manifest(mock: MockWebServer, size: Long, sha256: String): MockResponse =
        MockResponse.Builder().body(
            """{"tag_name":"v$next","draft":false,"prerelease":false,"body":"Local upgrade fixture",
               "assets":[{"name":"$asset","state":"uploaded","size":$size,"digest":"sha256:$sha256",
                          "browser_download_url":"${mock.url("/$asset")}"}]}""".trimIndent(),
        ).build()

    private suspend fun AppUpdateCoordinator.await(predicate: (UpdateState) -> Boolean): UpdateState =
        withTimeoutOrNull(25_000) { state.first(predicate) } ?: error("Unexpected update state: ${state.value}")

    private suspend fun testUpdate(
        directory: File = File(context.cacheDir, "qa-updates-" + UUID.randomUUID()),
        keep: Boolean = false,
        block: suspend (MockWebServer, AppUpdateCoordinator, File) -> Unit,
    ) {
        val cert = HeldCertificate.Builder().commonName("Semplice update test")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val http = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            MockWebServer().use { server ->
                server.useHttps(serverTls.sslSocketFactory())
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                val source = GitHubReleases(
                    http, server.url("/latest"),
                    assetAllowed = { url, name -> url == server.url("/$name") },
                    cdnAllowed = { url -> url == server.url("/cdn") },
                )
                block(server, AppUpdateCoordinator(context, scope, source, directory), directory)
            }
        } finally {
            scope.cancel()
            if (!keep) directory.deleteRecursively()
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdown()
        }
    }
}
