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

    @Test fun bothSignedUpgradesKeepUserChoicesAndRequireReviewForNewPermissions() = runBlocking {
        val path = System.getenv("SEMPLICE_TEST_RELEASES")
        assumeTrue("Set SEMPLICE_TEST_RELEASES to the local releases directory", !path.isNullOrBlank())
        val releases = File(requireNotNull(path))
        for ((player, plugins) in listOf("1.0.1" to "1.0.0", "1.0.2" to "1.0.1")) {
            val apk = releases.resolve("v$player/Semplice-$player.apk")
            val root = temporary.newFolder("v$player")
            val ids = setOf("ai-library", "batch-workspace", "ai-statistics", "listening-statistics")
            val old = ZipFile(apk).use { archive ->
                PackageStore(root, PLUGIN_PUBLIC_KEY,
                    bundledAssets = { name -> archive.getInputStream(requireNotNull(archive.getEntry("assets/$name"))) },
                    releases = ids.associateWith { BundledRelease(plugins) },
                ).apply { awaitReady() }
            }
            val before = old.installed.value.associateBy { it.manifest.id }
            assertEquals(ids, before.keys)
            for ((id, p) in before) {
                assertTrue(p.signed)
                assertEquals(plugins, p.manifest.version)
                assertTrue("Missing $id upgrade from $player", p.digest in BUNDLED_RELEASES.getValue(id).previous)
                // The first player with bundled plugins recorded presence with an empty marker.
                if (player == "1.0.1") root.resolve(".bundled-$id.seen").writeText("")
            }
            old.permissions("ai-library", setOf("storage"))
            old.writeValue("ai-library", "mode", "metadata")
            old.pin("ai-library", true)
            old.enable("batch-workspace", false)
            val retained = if (player == "1.0.1") {
                old.remove("ai-statistics", clearData = false)
                ids - "ai-statistics"
            } else {
                old.permissions("ai-statistics", setOf("statistics"))
                ids
            }
            old.permissions("listening-statistics", setOf("statistics", "storage"))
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
                assertEquals(id != "library-health", p.canRollback)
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
            assertTrue(statistics.pendingReview)
            assertFalse(statistics.readyToRun)
            assertEquals(setOf("statistics", "storage"), statistics.permissions)
            assertTrue("library" in statistics.manifest.permissions)
            store.permissions("listening-statistics", statistics.permissions, statistics.digest)
            assertEquals("false", store.readValue("listening-statistics", "covers"))

            val health = after.getValue("library-health")
            assertTrue(health.enabled && health.pendingReview && health.permissions.isEmpty())
            store.remove("library-health", clearData = false)
            store.rollback("ai-library")
            val restart = upgrade()
            assertEquals(retained, restart.installed.value.map { it.manifest.id }.toSet())
            assertEquals(before.getValue("ai-library").digest, restart.installed.value.single { it.manifest.id == "ai-library" }.digest)
            assertEquals("metadata", restart.readValue("ai-library", "mode"))
            assertEquals(setOf("statistics", "storage"), restart.granted("listening-statistics"))
        }
    }
}
