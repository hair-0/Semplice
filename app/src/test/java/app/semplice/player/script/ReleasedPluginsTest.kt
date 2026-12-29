package app.semplice.player.script

import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Optional local release check. Historical APKs never enter the source tree or runtime assets. */
class ReleasedPluginsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun signedUpgradesKeepUserChoicesAndRemoveObsoletePermissions(): Unit = runBlocking {
        val path = System.getenv("SEMPLICE_TEST_RELEASES")
        assumeTrue("Set SEMPLICE_TEST_RELEASES to the local releases directory", !path.isNullOrBlank())
        val released = File(requireNotNull(path), "v1.0.1/Semplice-1.0.1.apk")
        verifyUpgrade(released, "1.0.0")
        verifyUpgrade(File(path, "v1.0.2/Semplice-1.0.2.apk"), "1.0.2")
        val alpha = File(path, "v1.0.2-alpha/Semplice-1.0.2-alpha.apk")
        if (alpha.isFile) verifyUpgrade(alpha, "1.0.3")
        for (tag in listOf("1.0.2-beta", "1.0.3-alpha")) {
            val previous = File(path, "v$tag/Semplice-$tag.apk")
            if (previous.isFile) verifyUpgrade(previous, "1.0.4")
        }
        // Build 19 was a candidate. Its filename is now used by the five-plugin release.
        System.getenv("SEMPLICE_TEST_BUILD_19_APK")?.takeIf { it.isNotBlank() }?.let {
            verifyUpgrade(File(it), "1.0.1")
        }
    }

    private suspend fun verifyUpgrade(apk: File, plugins: String) {
        for (removeStatistics in listOf(false, true)) {
            val root = temporary.newFolder()
            val ids = if (plugins in setOf("1.0.2", "1.0.3", "1.0.4")) BUNDLED_PLUGIN_IDS else BUNDLED_PLUGIN_IDS - "library-health"
            val previous = ids.associateWith {
                when {
                    it == "library-health" -> "1.0.0"
                    it == "ai-statistics" && plugins in setOf("1.0.3", "1.0.4") -> "1.0.2"
                    plugins == "1.0.4" && it != "ai-library" -> "1.0.3"
                    else -> plugins
                }
            }
            val old = ZipFile(apk).use { archive ->
                PackageStore(root, PLUGIN_PUBLIC_KEY,
                    bundledAssets = { name -> archive.getInputStream(requireNotNull(archive.getEntry("assets/$name"))) },
                    releases = previous.mapValues { BundledRelease(it.value) },
                ).apply { awaitReady() }
            }
            val before = old.installed.value.associateBy { it.manifest.id }
            assertEquals(ids, before.keys)
            for ((id, p) in before) {
                assertTrue(p.signed)
                assertEquals(previous[id], p.manifest.version)
                val release = BUNDLED_RELEASES.getValue(id)
                if (release.version != previous[id])
                    assertTrue("Missing $id upgrade from plugin $plugins", p.digest in release.previous)
                // The first player with bundled plugins recorded presence with an empty marker.
                if (plugins == "1.0.0") root.resolve(".bundled-$id.seen").writeText("")
            }
            old.permissions("ai-library", setOf("storage"))
            old.writeValue("ai-library", "mode", "metadata")
            old.pin("ai-library", true)
            old.enable("batch-workspace", false)
            val retained = if (removeStatistics) {
                old.remove("ai-statistics", clearData = false)
                ids - "ai-statistics"
            } else {
                old.permissions("ai-statistics", setOf("statistics"))
                ids
            }
            val permissions = setOf("statistics", "storage", "library")
            old.permissions("listening-statistics",
                permissions.intersect(before.getValue("listening-statistics").manifest.permissions.toSet()))
            old.writeValue("listening-statistics", "covers", "false")

            suspend fun upgrade() = PackageStore(root, PLUGIN_PUBLIC_KEY, bundledAssets = { name ->
                File("src/main/assets", name).inputStream()
            }).apply { awaitReady() }

            val store = upgrade()
            val after = store.installed.value.associateBy { it.manifest.id }
            assertEquals(retained + "library-health", after.keys)
            for ((id, p) in after) {
                assertTrue(p.signed)
                assertEquals(BUNDLED_RELEASES.getValue(id).version, p.manifest.version)
                assertEquals(id in before && previous[id] != p.manifest.version, p.canRollback)
                if (previous[id] == p.manifest.version) assertEquals(before.getValue(id).digest, p.digest)
            }
            if ("ai-statistics" in retained) {
                assertTrue(after.getValue("ai-statistics").readyToRun)
                assertEquals(setOf("statistics"), store.granted("ai-statistics"))
            }
            assertFalse(after.getValue("batch-workspace").enabled)
            assertTrue(after.getValue("ai-library").pinned)
            assertEquals(setOf("storage"), store.granted("ai-library"))
            assertEquals("metadata", store.readValue("ai-library", "mode"))
            val statistics = after.getValue("listening-statistics")
            assertFalse(statistics.pendingReview)
            assertTrue(statistics.readyToRun)
            assertEquals(setOf("statistics", "storage"), statistics.permissions)
            assertFalse("library" in statistics.manifest.permissions)
            store.permissions("listening-statistics", statistics.permissions, statistics.digest)
            assertEquals("false", store.readValue("listening-statistics", "covers"))

            val health = after.getValue("library-health")
            assertTrue(health.enabled && health.pendingReview && health.permissions.isEmpty())
            store.remove("library-health", clearData = false)
            store.rollback("ai-library")
            val restart = upgrade()
            assertEquals(retained - "library-health", restart.installed.value.map { it.manifest.id }.toSet())
            assertEquals(before.getValue("ai-library").digest, restart.installed.value.single { it.manifest.id == "ai-library" }.digest)
            assertEquals("metadata", restart.readValue("ai-library", "mode"))
            assertEquals(setOf("statistics", "storage"), restart.granted("listening-statistics"))
        }
    }
}
