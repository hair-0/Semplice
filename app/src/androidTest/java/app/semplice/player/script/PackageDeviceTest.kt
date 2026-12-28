package app.semplice.player.script

import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PackageDeviceTest {
    @Test fun smallIconsAndLargeArtworkUseNonzeroSampling() {
        val pixels = android.graphics.Bitmap.createBitmap(1024, 512, android.graphics.Bitmap.Config.ARGB_8888)
        val png = java.io.ByteArrayOutputStream().use {
            pixels.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
        pixels.recycle()
        val image = requireNotNull(decodeIcon(png, 64))
        assertTrue(image.width in 64..128)
        assertTrue(image.height in 32..64)
        image.recycle()
        assertEquals(null, decodeIcon(byteArrayOf(1, 2)))
        assertNull(decodeIcon(png, 0))
        assertNull(decodeIcon(png, Int.MAX_VALUE))
    }

    @Test fun manifestIconsStayWarmAcrossPermissionChangesAndClearOnMemoryPressure(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "icon-test-").toFile()
        try {
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY, context.contentResolver, context.assets::open)
            store.awaitReady()
            val icons = PluginIcons(store)
            val bundled = store.installed.value
            assertEquals(BUNDLED_PLUGIN_IDS, bundled.map { it.manifest.id }.toSet())
            for (p in bundled) {
                assertTrue(p.pendingReview)
                assertNull(icons.cached(p))
                assertTrue(requireNotNull(icons.load(p)).width > 0)
            }
            for (p in bundled) {
                val first = requireNotNull(icons.cached(p))
                assertTrue(first === icons.load(p.copy(permissions = setOf("storage"))))
                val newer = p.copy(digest = "0".repeat(64))
                assertNull(icons.cached(newer))
                assertTrue(runCatching { icons.load(newer) }.isFailure)
            }
            icons.clear()
            for (p in bundled) assertNull(icons.cached(p))
        } finally { root.deleteRecursively() }
    }

    @Test fun importingRequiresReviewAndAnIdenticalZipDoesNotInstallTwice() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "import-test-").toFile()
        val location = File(context.cacheDir, "lyric-cards").apply { mkdirs() }
        val source = File.createTempFile("local-", ".zip", location)
        try {
            val id = "listening-statistics"
            val version = BUNDLED_RELEASES.getValue(id).version
            context.assets.open("plugins/$id-$version.zip").use { input ->
                source.outputStream().use { output -> input.copyTo(output) }
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".lyriccards", source)
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY, context.contentResolver, context.assets::open)
            store.awaitReady()
            store.remove(id, clearData = true)
            val engine = ScriptEngine(context)
            val controller = PluginImport(store, this, engine::validate)
            suspend fun ready() = withTimeout(45_000) { requireNotNull(controller.state.first { it?.busy == false }) }
            controller.open(uri)
            controller.fail("uri") // Competing invalid intent cannot interrupt a running preview.
            val review = ready()
            assertEquals(ImportStep.REVIEW, review.step)
            assertEquals(requireNotNull(review.preview).manifest.permissions.toSet(), review.grants)
            assertFalse(store.installed.value.any { it.manifest.id == id })
            val grant = requireNotNull(review.preview).manifest.permissions.first()
            controller.selectGrants(emptySet())
            controller.toggle(grant)
            controller.confirm()
            assertEquals(ImportStep.COMPLETE, ready().step)
            assertEquals(setOf(grant), store.granted(id))
            controller.open(uri)
            assertTrue(ready().duplicate)
            assertFalse(store.installed.value.single { it.manifest.id == id }.canRollback)
            store.remove(id, clearData = true)
            controller.show(ImportStep.RESTORE)
            controller.restore(id)
            assertEquals(review.preview.digest, ready().preview?.digest)
            controller.close()
            assertFalse(store.installed.value.any { it.manifest.id == id })
        } finally {
            source.delete()
            root.deleteRecursively()
        }
    }

    @Test fun multipleDocumentsKeepIndependentGrantsAndSkipInvalidFiles(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "multi-import-").toFile()
        val location = File(context.cacheDir, "lyric-cards").apply { mkdirs() }
        val sources = List(3) { File.createTempFile("batch-", ".zip", location) }
        try {
            val ids = listOf("listening-statistics", "library-health")
            ids.forEachIndexed { index, id ->
                val version = BUNDLED_RELEASES.getValue(id).version
                context.assets.open("plugins/$id-$version.zip").use { input ->
                    sources[index].outputStream().use { input.copyTo(it) }
                }
            }
            sources[2].writeText("<html>Not a zip</html>")
            val files = sources.map { FileProvider.getUriForFile(context, context.packageName + ".lyriccards", it) }
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY, context.contentResolver)
            val controller = PluginImport(store, this) {}
            suspend fun ready() = withTimeout(45_000) { requireNotNull(controller.state.first { it?.busy == false }) }
            controller.openMany(files + files.first())
            val first = ready()
            assertEquals(ImportStep.BATCH, first.step)
            assertEquals(3, first.queue.size)
            assertEquals(sources.map { it.name }, first.queue.map { it.fileName })
            assertNull(first.checking)
            assertEquals("webpage", first.queue.last().issue)
            controller.inspect(3)
            assertEquals(ImportStep.BATCH, ready().step)
            controller.inspect(1)
            val grant = requireNotNull(ready().preview).manifest.permissions.first()
            controller.selectGrants(emptySet())
            controller.toggle(grant)
            // Invalid secondary intents must not discard a pending review or inherit its grants.
            controller.receive(emptyList())
            controller.resolve(requireNotNull(controller.incoming.value), true)
            assertEquals(ImportStep.REVIEW, ready().step)
            assertEquals(setOf(grant), ready().grants)
            controller.receive(List(MAX_IMPORT_FILES + 1) { files[0] })
            controller.resolve(requireNotNull(controller.incoming.value), true)
            assertEquals(setOf(grant), ready().grants)
            controller.receive(listOf(files[1]))
            val firstOffer = requireNotNull(controller.incoming.value)
            assertEquals(setOf(grant), ready().grants)
            controller.resolve(firstOffer, false)
            assertEquals(setOf(grant), ready().grants)
            controller.receive(listOf(files[1]))
            val nextOffer = requireNotNull(controller.incoming.value)
            controller.resolve(firstOffer, true)
            assertSame(nextOffer, controller.incoming.value)
            val closed = launch(Dispatchers.Unconfined) { controller.state.first { it == null } }
            try {
                controller.resolve(nextOffer, true)
                assertEquals(ids[1], ready().preview?.manifest?.id)
                assertTrue("Switching files must keep the import open", closed.isActive)
            } finally { closed.cancel() }
            assertEquals(requireNotNull(ready().preview).manifest.permissions.toSet(), ready().grants)
            controller.receive(files)
            controller.resolve(requireNotNull(controller.incoming.value), true)
            assertEquals(ImportStep.BATCH, ready().step)
            controller.inspect(1)
            controller.selectGrants(emptySet())
            controller.toggle(grant)
            controller.back()
            assertTrue(store.installed.value.isEmpty())
            assertTrue(ready().grants.isEmpty())
            controller.inspect(2)
            assertEquals(requireNotNull(ready().preview).manifest.permissions.toSet(), ready().grants)
            controller.selectGrants(setOf("library"))
            // The review keeps the actual bytes, so deleting documents cannot swap the code.
            sources.forEach { it.delete() }
            controller.confirm()
            val after = ready()
            assertEquals(ImportStep.BATCH, after.step)
            assertNull(after.queue[1].preview)
            assertTrue(after.queue[1].installed)
            assertEquals(ids[1], store.installed.value.single().manifest.id)
            assertEquals(setOf("library"), store.granted(ids[1]))
            controller.close()
            assertNull(controller.state.value)
        } finally {
            sources.forEach { it.delete() }
            root.deleteRecursively()
        }
    }

    @Test fun reviewedScriptRunsAfterItsOriginalUriHasGone() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = ScriptEngine(context)
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "script-test-").toFile()
        val location = File(context.cacheDir, "lyric-cards").apply { mkdirs() }
        val source = File.createTempFile("hello-", ".js", location)
        try {
            // The same content URI contract used by the system document picker.
            source.writeText("""
                // @semplice {"id":"example.hello","name":"Hello","version":"1.0.0","author":"Test","description":"A demo","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":[]}
                definePlugin({home({lang}) {return {title:lang==="zh"?"你好":"Hello"};}});
            """.trimIndent())
            val uri = FileProvider.getUriForFile(context, context.packageName + ".lyriccards", source)
            val store = PackageStore(root, PLUGIN_PUBLIC_KEY, context.contentResolver)
            val preview = store.preview(uri)
            assertFalse(preview.signed)
            assertTrue(store.installed.value.isEmpty())
            assertTrue(source.delete())
            store.install(preview, emptySet(), engine::validate)
            val id = preview.manifest.id
            val code = store.source(id, preview.digest)
            val result = engine.invoke(code, "home", """{"lang":"zh"}""") { _, _ -> error("Unexpected host call") }
            assertEquals("""{"title":"你好"}""", result)
            store.remove(id, clearData = true)
            assertFalse(store.allowed(id, preview.digest))
        } finally {
            source.delete()
            root.deleteRecursively()
        }
    }
}
