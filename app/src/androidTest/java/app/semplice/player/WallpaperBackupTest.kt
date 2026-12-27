package app.semplice.player

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.ai.PromptKind
import app.semplice.player.playback.DisplayLanguages
import app.semplice.player.playback.SongTextMode
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperBackupTest {
    @Test fun dynamicBackgroundKeepsOriginalBytesAcrossPageOverridesBackupAndFailedReplacements() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graph = context.sempliceGraph
        val themes = graph.themeImages
        val original = File.createTempFile("before-", ".zip", context.cacheDir)
        val archive = File.createTempFile("after-", ".zip", context.cacheDir)
        val source = File.createTempFile("two-frames-", ".gif", context.cacheDir)
        // Two 1×1 GIF89a frames, dark then light.
        val data = ("47494638396101000100800000000000ffffff" +
            "21f904000a0000002c0000000001000100000202440100" +
            "21f90400140000002c00000000010001000002024c01003b").hexToByteArray()
        graph.archive.export(Uri.fromFile(original))
        try {
            source.writeBytes(data)
            themes.replace(ThemePack.LIGHT, Uri.fromFile(source))
            themes.replace(ThemePack.DARK, Uri.fromFile(source), StylePage.QUEUE)
            themes.gradient(ThemePack.LIGHT, StylePage.PLAYER, "flow-orchid")
            val saved = requireNotNull(graph.settings.settings.first().lightBackground)
            assertEquals(BackgroundKind.ANIMATION, saved.kind)
            graph.settings.tuneBackground(ThemePack.LIGHT, saved.file, speed = 150)
            assertNotNull(themes.animation(saved.copy(speed = 150)))
            // Import a content-addressed sprite with four time rows.
            val pixels = android.graphics.Bitmap.createBitmap(32, 64, android.graphics.Bitmap.Config.ARGB_8888)
            val encoded = java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(encoded).use { out ->
                val json = """{"version":1,"frames":2,"fps":6,"rows":4}""".toByteArray()
                out.writeInt(json.size)
                out.write(json)
                pixels.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            val sprite = encoded.toByteArray()
            val name = java.security.MessageDigest.getInstance("SHA-256").digest(sprite).toHexString() + ".sprite"
            val file = File(context.filesDir, "theme-backgrounds/$name")
            file.writeBytes(sprite)
            themes.editVisual { it.copy(banner = it.banner.copy(custom = name, hero = 3)) }
            val expected = graph.settings.settings.first().snapshot()
            assertEquals(saved.file, expected.visual.wallpapers["QUEUE/DARK"]?.file)
            source.writeText("not an animation")
            assertTrue(runCatching { themes.replace(ThemePack.LIGHT, Uri.fromFile(source)) }.isFailure)
            assertEquals(expected, graph.settings.settings.first().snapshot())
            val languages = SongTextMode(display = DisplayLanguages("ja", "en", "original", "zh-Hant"))
            val prompts = graph.aiTools.profiles.prompts
            val overrideText = "QA title preference"
            graph.languages.choose(null, languages)
            prompts.set(PromptKind.TITLE, overrideText)
            graph.archive.export(Uri.fromFile(archive))
            ZipFile(archive).use { zip ->
                val manifest = zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().use { JSONObject(it.readText()) }
                assertEquals(7, manifest.getInt("version"))
                assertFalse(manifest.getJSONObject("userPreferences").has("plugins"))
                val prefs = manifest.getJSONObject("userPreferences")
                assertEquals(overrideText, prefs.getJSONObject("prompts").getString("TITLE"))
                assertEquals("zh-Hant", prefs.getJSONObject("songLanguage").getJSONObject("display").getString("sub"))
                assertFalse(manifest.getJSONObject("models").has("key"))
                assertFalse(manifest.getJSONObject("settings").has("info_network"))
                assertTrue(manifest.has("associations"))
                assertArrayEquals(data, zip.getInputStream(zip.getEntry("assets/" + saved.file)).use { it.readBytes() })
            }
            themes.remove(ThemePack.LIGHT)
            themes.remove(ThemePack.DARK, StylePage.QUEUE)
            themes.editVisual { it.copy(banner = PixelSceneOptions()) }
            assertFalse(file.exists())
            graph.settings.setInfoNetwork(true)
            graph.languages.choose(null, null)
            prompts.set(PromptKind.TITLE, "")
            graph.archive.restore(Uri.fromFile(archive))
            assertEquals(languages, graph.languages.own(null))
            assertEquals(overrideText, prompts.snapshot().values["TITLE"])
            assertEquals("ASK",graph.settings.settings.first().infoNetwork)
            assertEquals(expected, graph.settings.settings.first().snapshot())
            assertNotNull(themes.load(saved))
            assertArrayEquals(sprite, file.readBytes())
            assertEquals(2, decodeSprite(file).spec.frames)
        } finally {
            try { graph.archive.restore(Uri.fromFile(original)) }
            finally { original.delete(); archive.delete(); source.delete() }
        }
    }
}
