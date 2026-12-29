package app.semplice.player

import kotlinx.coroutines.flow.first
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.IntSize
import app.semplice.player.data.*
import app.semplice.player.design.samplePhoto
import app.semplice.player.design.themePalette
import app.semplice.player.library.CoverCache
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricLine
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlayerBackgroundDeviceTest : PlayerSmokeFixture() {
    private val purple = 0xff9130c8.toInt()

    private fun png(pixel: (Int, Int) -> Int): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 120) for (x in 0 until 120) bitmap.setPixel(x, y, pixel(x, y))
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            return bytes.toByteArray()
        } finally { bitmap.recycle() }
    }

    private fun chooseBackground(source: BackgroundSource) {
        waitForTag("player-cover")
        compose.onNodeWithTag("player-cover").performClick()
        waitForTag("player-background")
        compose.onNodeWithTag("player-background").performScrollTo().performClick()
        waitForTag("background-source-$source")
        compose.onNodeWithTag("background-source-$source").performScrollTo().performClick()
        compose.onNodeWithTag("page-apply").assertIsEnabled().performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("page-editor-PLAYER").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("cover-done").performClick()
        val visual = runBlocking { graph.settings.settings.first().visual }
        assertEquals(source, visual.playerBackgrounds["LIGHT"]?.source)
        assertEquals(BackgroundSource.SOLID, visual.playerBackgrounds["DARK"]?.source)
    }

    // A high-contrast photo used to create opaque rounded strips on every one of these rows.
    // Count original photo pixels over a broad central area to allow for font and icon differences.
    private fun photoFraction(tag: String): Float {
        // The pager can retain the off-screen lyrics heading next to the cover heading.
        val nodes = compose.onAllNodesWithTag(tag)
        val match = nodes.fetchSemanticsNodes().indices.map { nodes[it] }.firstOrNull { it.isDisplayed() }
            ?: throw AssertionError("No visible $tag")
        val pixels = match.captureToImage().toPixelMap()
        val expected = Color(purple)
        var clear = 0
        var total = 0
        for (y in pixels.height / 8 until pixels.height * 7 / 8 step 3) {
            for (x in pixels.width / 5 until pixels.width * 4 / 5 step 3) {
                val c = pixels[x, y]
                if (abs(c.red - expected.red) < .025f && abs(c.green - expected.green) < .025f &&
                    abs(c.blue - expected.blue) < .025f) clear++
                total++
            }
        }
        return clear.toFloat() / total.coerceAtLeast(1)
    }

    @Test fun mixedPhotoKeepsRowsClearAndCoverRecoversWithoutChangingTheSelectedSource() {
        val saved = runBlocking { graph.settings.settings.first() }
        val player = connect()
        val id = trackId(fixture("qa.wav", "audio/wav"))
        val file = File(context.filesDir, "theme-backgrounds/" + UUID.randomUUID().toString().replace("-", "") + ".png")
        try {
            file.parentFile!!.mkdirs()
            file.writeBytes(png { x, _ ->
                when {
                    x < 15 -> android.graphics.Color.WHITE
                    x >= 105 -> android.graphics.Color.BLACK
                    else -> purple
                }
            })
            runBlocking {
                graph.settings.setTheme(ThemeMode.LIGHT)
                graph.settings.setBackground(ThemePack.LIGHT,
                    ThemeBackground(file.name, blur = 0, visibility = 100, fit = WallpaperFit.STRETCH))
                graph.settings.editVisual {
                    it.copy(playerLayout = PlayerLayout.CLASSIC, pageMotion = false, globalWallpaper = true,
                        playerBackgrounds = mapOf("LIGHT" to PlayerBackground(BackgroundSource.GLOBAL),
                            "DARK" to PlayerBackground(BackgroundSource.SOLID)))
                }
                graph.lyrics.saveDraft(id, listOf(LyricLine(0, "First cue"), LyricLine(3000, "Second cue")))
            }
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            awaitPlayer(60_000) { player.currentMediaItem?.mediaId == id && player.playerError == null }
            onPlayerLooper { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-nav")
            compose.waitUntil(30_000) { photoFraction("player-nav") > .35f }
            for (layout in PlayerLayout.choices) {
                runBlocking { graph.settings.editVisual { it.copy(playerLayout = layout) } }
                compose.waitForIdle()
                for (tag in listOf("player-nav", "player-heading", "player-tool-row", "player-seek-container", "player-transport")) {
                    val fraction = photoFraction(tag)
                    assertTrue("$layout $tag preserves the photo, actual fraction $fraction", fraction > .35f)
                }
                val paged = compose.onAllNodesWithTag("player-tab-lyrics").fetchSemanticsNodes().isNotEmpty()
                if (paged) compose.onNodeWithTag("player-tab-lyrics").performClick()
                waitForTag("player-lyrics-lines")
                assertTrue("$layout lyrics", photoFraction("player-lyrics-pane") > .35f)
                if (paged) {
                    compose.onNodeWithTag("player-tab-cover").performClick()
                    compose.waitUntil(60_000) { compose.onNodeWithTag("player-cover").isDisplayed() }
                }
            }

            chooseBackground(BackgroundSource.COVER)
            fun assertFallback() {
                waitForTag("player-cover-fallback")
                val fallback = compose.onNodeWithTag("player-cover-fallback").captureToImage().toPixelMap()
                assertEquals(themePalette(false).background.toArgb(), fallback[2, fallback.height / 2].toArgb())
                compose.onNodeWithTag("player-artwork-background").assertDoesNotExist()
            }
            assertFallback()
            compose.activityRule.scenario.recreate()
            assertFallback()
            val green = png { _, _ -> android.graphics.Color.GREEN }
            runBlocking { graph.covers.setOverride(id, green) }
            waitForTag("player-artwork-background")
            compose.waitUntil(30_000) {
                val art = compose.onNodeWithTag("player-artwork-background").captureToImage().toPixelMap()
                val color = art[4, art.height / 3]
                color.green - color.red > .12f
            }
            runBlocking { graph.covers.clearOverride(id) }
            assertFallback()
            assertEquals(BackgroundSource.COVER, runBlocking {
                graph.settings.settings.first().visual.playerBackgrounds["LIGHT"]?.source
            })
            runBlocking { graph.covers.setOverride(id, green) }
            waitForTag("player-artwork-background")
            chooseBackground(BackgroundSource.GLOBAL)
            compose.waitUntil(30_000) { photoFraction("player-nav") > .35f }
            chooseBackground(BackgroundSource.COVER)
            waitForTag("player-artwork-background")
            compose.onNodeWithTag("player-cover-fallback").assertDoesNotExist()
        } finally {
            runBlocking {
                graph.covers.clearOverride(id)
                graph.lyrics.clear(id)
                graph.settings.setBackground(ThemePack.LIGHT, saved.lightBackground)
                graph.settings.editVisual { saved.visual }
                graph.settings.setTheme(saved.theme)
            }
            file.delete()
        }
    }

    @Test fun cropAndTransparencyDetermineLocalForegroundColors() {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 64) for (x in 0 until 64) {
                bitmap.setPixel(x, y, if (y < 32) android.graphics.Color.WHITE else android.graphics.Color.BLACK)
            }
            val prefs = ThemeBackground("a".repeat(32) + ".png", blur = 0, visibility = 100)
            val viewport = IntSize(640, 640)
            val both = samplePhoto(bitmap, prefs, Color.Black, viewport)
            assertTrue(both.mixed && both.topLight && !both.bottomLight)
            val top = samplePhoto(bitmap, prefs.copy(fit = WallpaperFit.CUSTOM, zoom = 300, focusY = 0), Color.Black, viewport)
            assertTrue(top.light && !top.mixed)
            val transparent = samplePhoto(bitmap, prefs.copy(visibility = 10), Color.White, viewport)
            assertTrue(transparent.light && !transparent.mixed)
        } finally { bitmap.recycle() }
    }

    @Test fun aTransientReadErrorCannotPoisonThePlayerAfterAListMiss() = runBlocking {
        val cache = CoverCache(context)
        val file = File(context.cacheDir, "temporary-" + UUID.randomUUID() + ".wav")
        val track = Track(id = file.name, uri = Uri.fromFile(file).toString(), title = "Test")
        try {
            assertNull(cache.load(track, 640))
            assertTrue(cache.loadPlayer(track, 640).retryable)
            file.outputStream().use { out -> instrumentation.context.assets.open("audio/qa.wav").use { it.copyTo(out) } }
            val empty = cache.loadPlayer(track, 640)
            assertNull(empty.bitmap)
            assertFalse(empty.retryable)
            cache.setOverride(track.id, png { _, _ -> purple })
            assertEquals(purple, cache.loadPlayer(track, 640).bitmap?.getPixel(32, 32))
        } finally {
            cache.clearOverride(track.id)
            file.delete()
        }
    }
}
