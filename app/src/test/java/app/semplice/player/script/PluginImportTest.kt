package app.semplice.player.script

import java.io.FileNotFoundException
import java.io.IOException
import java.net.UnknownHostException
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test

class PluginImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun deniedShareDiscardsThePreviousReviewAndItsGrants() = runBlocking {
        val assets = File("src/main/assets")
        val store = PackageStore(temporary.newFolder(), PLUGIN_PUBLIC_KEY, bundledAssets = {
            assets.resolve(it).inputStream()
        })
        store.awaitReady()
        store.remove("ai-library", clearData = true)
        val importer = PluginImport(store, this) {}
        importer.show(ImportStep.RESTORE)
        importer.restore("ai-library")
        withTimeout(5_000) { importer.state.first { it?.busy == false } }
        assertEquals(ImportStep.REVIEW, importer.state.value?.step)
        val review = requireNotNull(importer.state.value)
        assertEquals(review.preview!!.manifest.permissions.toSet(), review.grants)
        importer.selectGrants(setOf("not-declared"))
        assertEquals(review, importer.state.value)
        importer.selectGrants(emptySet())
        importer.toggle("storage")
        assertEquals(setOf("storage"), importer.state.value?.grants)
        importer.open(null)
        assertEquals(ImportState(issue = "uri"), importer.state.value)
        assertTrue(store.installed.value.none { it.manifest.id == "ai-library" })
    }

    @Test fun githubLinksGuideUsersToBrowserAndDownloadOnlyIndividualFiles() {
        val repo = "https://github.com/owner/repo"
        val releases = "$repo/releases"
        for (url in listOf(repo, "$repo.git", "git@github.com:owner/repo.git", "$repo/tree/main", "$repo/archive/main.zip", "$releases/latest")) {
            assertEquals(ImportLink(null, releases), importLink("  $url  "))
        }
        assertEquals(ImportLink(null, "$releases/tag/v1.1"), importLink("$releases/tag/v1.1?tab=abc"))
        for (url in listOf("$releases/download/v1.0/demo.zip", "$releases/latest/download/demo.zip", "$repo/raw/main/demo.js")) {
            assertEquals(ImportLink(url, releases), importLink(url))
        }
        val ordinary = "https://example.org/download?id=1"
        assertEquals(ImportLink(ordinary, null), importLink(ordinary))
    }

    @Test fun localLabelsDropDirectoriesAndControlsAndPreserveTheExtension() {
        assertEquals("hello.zip", importFileName("remote/folder/hell\u202eo.\nzip"))
        assertEquals("test.js", importFileName("C:\\Downloads\\test.js"))
        assertEquals("", importFileName("content://private/folder/document"))
        assertEquals("", importFileName("pkg.zip?token=private"))
        assertEquals("", importFileName(null))
        val long = importFileName("📁".repeat(120) + ".zip")
        assertTrue(long.length <= 100)
        assertTrue(long.endsWith(".zip"))
        assertEquals(long, long.encodeToByteArray().decodeToString())
    }

    @Test fun interruptedReviewAndStorageFailureLeaveTheSheetUsable() = runBlocking {
        val store = PackageStore(temporary.newFolder(), PLUGIN_PUBLIC_KEY, bundledAssets = {
            File("src/main/assets", it).inputStream()
        })
        store.awaitReady()
        store.remove("library-health", clearData = true)
        var attempt = 0
        val importer = PluginImport(store, this) {
            when (++attempt) {
                1 -> throw kotlinx.coroutines.CancellationException("detached validator")
                2 -> throw IOException("private storage path")
            }
        }
        suspend fun ready() = withTimeout(5_000) { requireNotNull(importer.state.first { it?.busy == false }) }
        importer.show(ImportStep.RESTORE)
        importer.restore("library-health")
        assertEquals(ImportStep.REVIEW, ready().step)
        importer.confirm()
        assertEquals("interrupted", ready().issue)
        importer.confirm()
        assertEquals("install", ready().issue)
        assertTrue(store.installed.value.none { it.manifest.id == "library-health" })
        importer.confirm()
        assertEquals(ImportStep.COMPLETE, ready().step)
        assertNull(ready().issue)
        importer.close()
        assertNull(importer.state.value)
    }

    @Test fun failedLocalReadsDoNotAskUsersToChangeNetworkSettings() = runBlocking {
        val rows = inspectPackages(2) {
            if (it == 0) throw IOException("bad provider")
            throw java.util.zip.ZipException("bad zip")
        }
        assertEquals(listOf("uri", "damaged"), rows.map { it.issue })
        assertEquals("network", importFailure(IOException("http_502")))
    }

    @Test fun passwordsTokensAndNonHttpsLinksAreNeverSubmitted() {
        for (url in listOf("https://one:two@example.org/demo.zip", "https://x.org/a?ToKeN=abc",
            "https://x.org/?access_token=abc", "http://x.org/a", "file:///a", "https://x.org/a#b",
            "https://x.org/a\nb", "https://x.org/" + "a".repeat(4096))) {
            assertThrows(IllegalArgumentException::class.java) { importLink(url) }
        }
    }

    @Test fun shortcutsOnlyKeepBrowserPagesAndDropGithubDownloadPaths() {
        assertEquals("https://github.com/a/repo/releases", releasePage("https://github.com/a/repo/releases/tag/v2"))
        assertEquals("https://github.com/a/repo/releases", releasePage("https://github.com/a/repo/releases/download/v2/demo.zip"))
        assertEquals("https://example.org/updates/", releasePage(" https://example.org/updates/ "))
        assertNull(releasePage("  "))
        for (address in listOf("http://example.org/", "https://localhost", "https://corp.local/",
            "https://example.org:8080/", "https://1.1.1.1/", "https://127.0.0.1/", "file:///home",
            "https://example.org/?token=secret", "https://example.org/#secret", "https://token@example.org/",
            "https://example.org/%0Dsecret", "https://example.org/\nnext", "https://github.com/")) {
            assertThrows(IllegalArgumentException::class.java) { releasePage(address) }
        }
    }

    @Test fun separatesSignInFromNetworkAndInvalidFileFailuresWithoutLeakingDetails() {
        for (status in listOf(401, 403, 404)) assertEquals("access", importFailure(IOException("http_$status")))
        assertEquals("network", importFailure(UnknownHostException("host")))
        assertEquals("address", importFailure(UnknownHostException("address")))
        assertEquals("uri", importFailure(FileNotFoundException("/private/path")))
        assertEquals("source_zip", importFailure(IllegalArgumentException("source_zip")))
        assertEquals("damaged", importFailure(IllegalArgumentException("raw input")))
    }
}
