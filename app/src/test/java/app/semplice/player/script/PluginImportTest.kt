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
