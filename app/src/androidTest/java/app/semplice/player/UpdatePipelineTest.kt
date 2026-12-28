package app.semplice.player

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import app.semplice.player.updates.ReleaseCheck
import app.semplice.player.updates.UpdateSource
import app.semplice.player.updates.sha256
import app.semplice.player.updates.signedArchive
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
import app.semplice.player.updates.PartialDownload
import app.semplice.player.updates.UpdateOffer
import okhttp3.HttpUrl.Companion.toHttpUrl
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

    @Test fun resumesOnlyTheMatchingVersionAfterRestart() {
        val dir = File(context.cacheDir, "partial-" + UUID.randomUUID())
        val offer = UpdateOffer(currentVersion.copy(patch = currentVersion.patch + 1),
            "https://github.com/hair-0/Semplice/releases/download/v$next/$asset".toHttpUrl(), 32L, "aa".repeat(32), "")
        try {
            PartialDownload(dir).prepare(offer).writeText("hello")
            assertEquals(5L, PartialDownload(dir).restore(BuildConfig.VERSION_NAME)?.partial)
            assertEquals(0L, PartialDownload(dir).prepare(offer.copy(sha256 = "bb".repeat(32))).length())
            assertEquals(null, PartialDownload(dir).restore(next))
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun resumingWithoutSpaceRetainsTheOriginalPrefixAndOnlyDeletesOwnedFiles() = runBlocking {
        val root = File(context.cacheDir, "qa-low-space-" + UUID.randomUUID())
        val dir = object : File(root.path) {
            @Volatile var available = 0L
            override fun getUsableSpace(): Long = available
        }
        val offer = UpdateOffer(currentVersion.copy(patch = currentVersion.patch + 1),
            "https://github.com/hair-0/Semplice/releases/download/v$next/$asset".toHttpUrl(), 32L, "ac".repeat(32), "")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val offsets = mutableListOf<Long>()
        try {
            val prefix = PartialDownload(root).prepare(offer).apply { writeText("hello") }
            val foreign = File(root, "update-unrelated.part.apk").apply { writeText("mine") }
            val source = object : UpdateSource {
                override suspend fun check(installed: InstalledVersion) = ReleaseCheck.Available(offer)
                override suspend fun download(offer: UpdateOffer, destination: File, progress: (Long) -> Unit) {
                    offsets.add(destination.length())
                    throw UpdateFailure(UpdateIssue.NETWORK)
                }
            }
            val updates = AppUpdateCoordinator(context, scope, source, dir)
            updates.await { it is UpdateState.Available && it.partial == 5L }
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.STORAGE && it.partial == 5L }
            assertTrue(offsets.isEmpty())
            assertEquals("hello", prefix.readText())
            assertEquals(5L, PartialDownload(root).restore(BuildConfig.VERSION_NAME)?.partial)
            dir.available = 16_384L
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.NETWORK && it.partial == 5L }
            assertEquals(listOf(5L), offsets)
            assertEquals(0L, PartialDownload(root).retained(offer.copy(size = 64L)))
            withContext(Dispatchers.Main) { updates.cancelDownload() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.DOWNLOAD_CANCELED }
            assertFalse(prefix.exists())
            assertEquals("mine", foreign.readText())
            assertEquals(null, PartialDownload(root).restore(BuildConfig.VERSION_NAME))
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test fun corruptedMarkersDoNotResurrectOrLeakOldPackages() {
        val dir = File(context.cacheDir, "qa-update-markers-" + UUID.randomUUID()).apply { mkdirs() }
        try {
            val foreign = File(dir, "ready-not-an-update.apk").apply { writeText("unrelated") }
            val unrelated = File(dir, "another.apk").apply { writeText("untouched") }
            val orphan = File(dir, "ready-" + "ab".repeat(32) + ".apk").apply { writeText("orphan") }
            File(dir, "ready.json").writeText("{".repeat(20_000))
            assertEquals(null, UpdateFiles(dir).recover(BuildConfig.VERSION_CODE.toLong()))
            assertFalse(orphan.exists())
            assertEquals("unrelated", foreign.readText())
            assertEquals("untouched", unrelated.readText())

            val url = "https://github.com/hair-0/Semplice/releases/download/v$next/"
            val offer = UpdateOffer(currentVersion.copy(patch = currentVersion.patch + 1),
                (url + asset).toHttpUrl(), 32L, "aa".repeat(32), "")
            val partial = PartialDownload(dir)
            for (mismatch in listOf(url + "Semplice-0.0.1.apk", url + "other.zip", url.replace("/v$next/", "/v0.0.1/") + asset)) {
                val file = partial.prepare(offer.copy(download = mismatch.toHttpUrl()))
                file.writeText("abc")
                assertEquals(null, partial.restore(BuildConfig.VERSION_NAME))
                assertFalse(file.exists())
            }
            val redacted = partial.prepare(offer.copy(download = (url + asset + "?token=private#text").toHttpUrl()))
            redacted.writeText("abc")
            assertFalse(File(dir, "pending.json").readText().contains("private"))
            assertEquals(offer, partial.restore(BuildConfig.VERSION_NAME)?.offer)
        } finally { dir.deleteRecursively() }
    }

    @Test fun resumesAValidRangeAndRestartsOnWrongOrUnsupportedRange() = runBlocking {
        for (code in listOf(206, 416, 200, -206)) testUpdate { mock, updates, dir ->
            updates.await { it == UpdateState.Idle }
            val expected = "aa".repeat(32)
            mock.enqueue(manifest(mock, 6L, expected))
            withContext(Dispatchers.Main) { updates.check() }
            val nextOffer = (updates.await { it is UpdateState.Available } as UpdateState.Available).offer
            PartialDownload(dir).prepare(nextOffer).writeText("abc")
            val first = when (code) {
                206 -> MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 3-5/6").body("def")
                -206 -> MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-2/6").body("bad")
                200 -> MockResponse.Builder().code(200).body("abcdef")
                else -> MockResponse.Builder().code(416)
            }
            mock.enqueue(first.build())
            if (code == 416 || code == -206) mock.enqueue(MockResponse.Builder().body("abcdef").build())
            withContext(Dispatchers.Main) { updates.download() }
            // Fixture intentionally has no valid package signature or digest.
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.BAD_APK }
            mock.takeRequest(2, TimeUnit.SECONDS)
            assertEquals("bytes=3-", mock.takeRequest(2, TimeUnit.SECONDS)?.headers?.get("Range"))
            if (code == 416 || code == -206) {
                val retry = checkNotNull(mock.takeRequest(2, TimeUnit.SECONDS))
                assertEquals(null, retry.headers["Range"])
            }
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
    }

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

    @Test fun slowPartialDownloadReportsSmallProgressPausesAndResumesFromClosedStream() = runBlocking {
        testUpdate { mock, updates, directory ->
            updates.await { it == UpdateState.Idle }
            val bytes = "a".repeat(8192)
            mock.enqueue(manifest(mock, bytes.length.toLong(), "00".repeat(32)))
            mock.enqueue(MockResponse.Builder().body(bytes).throttleBody(256, 2, TimeUnit.SECONDS).build())
            withContext(Dispatchers.Main) { updates.check() }
            updates.await { it is UpdateState.Available }
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Downloading && it.received in 1L until bytes.length.toLong() }
            withContext(Dispatchers.Main) { updates.pauseDownload() }
            val paused = updates.await { it is UpdateState.Available && it.partial > 0 } as UpdateState.Available
            assertEquals(null, paused.issue)
            val saved = paused.partial.toInt()
            assertEquals(saved.toLong(), directory.listFiles().orEmpty().single { it.name.endsWith(".part.apk") }.length())
            mock.enqueue(MockResponse.Builder().code(206)
                .addHeader("Content-Range", "bytes $saved-8191/8192").body(bytes.drop(saved)).build())
            withContext(Dispatchers.Main) { updates.download() }
            updates.await { it is UpdateState.Available && it.issue == UpdateIssue.BAD_APK }
            repeat(2) { mock.takeRequest(10, TimeUnit.SECONDS) }
            assertEquals("bytes=$saved-", mock.takeRequest(10, TimeUnit.SECONDS)?.headers?.get("Range"))
            assertTrue(directory.listFiles().orEmpty().isEmpty())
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
        val bytes = File(directory.apply { mkdirs() }, "test.apk").apply { writeText("APK") }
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

    @Test fun archiveContainsVerifiedCurrentSignersOnEverySupportedAndroidVersion() {
        val file = File(context.applicationInfo.sourceDir)
        checkInstallFixture(file, BuildConfig.VERSION_NAME, 0)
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
        checkInstallFixture(fixture, next, 1)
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

    @Suppress("DEPRECATION")
    private fun checkInstallFixture(fixture: File, expected: String, codeDelta: Long) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val pm = context.packageManager
        val installed = pm.getPackageInfo(context.packageName, flags)
        val app = requireNotNull(pm.signedArchive(fixture))
        assertEquals(installed.packageName, app.packageName)
        assertEquals(expected, app.versionName)
        assertEquals(installed.longVersionCode + codeDelta, app.longVersionCode)
        val minSdk = requireNotNull(app.applicationInfo).minSdkVersion
        assertTrue("Fixture needs API $minSdk", minSdk <= Build.VERSION.SDK_INT)
        val signers = requireNotNull(installed.signingInfo).apkContentsSigners
        assertTrue(signers.isNotEmpty())
        assertEquals(signers.toSet(), requireNotNull(app.signingInfo).apkContentsSigners.toSet())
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
