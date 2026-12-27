package app.semplice.player.script

import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
            assertTrue(review.grants.isEmpty())
            assertFalse(store.installed.value.any { it.manifest.id == id })
            val grant = requireNotNull(review.preview).manifest.permissions.first()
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
