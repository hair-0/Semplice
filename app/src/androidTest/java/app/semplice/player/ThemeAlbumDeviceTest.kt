package app.semplice.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.design.LocalDraftId
import app.semplice.player.design.PageSample
import app.semplice.player.design.SempliceTheme
import app.semplice.player.design.ThemeAlbum
import app.semplice.player.design.themePalette
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThemeAlbumDeviceTest {
    @get:Rule(order = 0) val slowDevice = emulatorTimeouts()
    @get:Rule(order = 1) val ui = createComposeRule()

    private fun withPattern(width: Int, stripe: (Int) -> Int,
                            inspect: (ThemeImages, String, ThemeBackground) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val images = context.sempliceGraph.themeImages
        val file = File.createTempFile("album-pattern-", ".png", context.cacheDir)
        val token = UUID.randomUUID().toString()
        try {
            val row = IntArray(width, stripe)
            val bitmap = Bitmap.createBitmap(width, 240, Bitmap.Config.ARGB_8888)
            try {
                repeat(bitmap.height) { y -> bitmap.setPixels(row, 0, width, 0, y, width, 1) }
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            inspect(images, token, runBlocking { images.stage(token, Uri.fromFile(file), null) })
        } finally {
            runBlocking { images.discardDraft(token) }
            file.delete()
        }
    }

    @Test fun zoomedAlbumResolvesDetailsMissingFromTheThumbnail() {
        // One red/blue period collapses into one pixel at the 480px thumbnail limit.
        withPattern(1920, { if (it % 4 < 2) android.graphics.Color.RED else android.graphics.Color.BLUE }) { images, id, photo ->
            val settings = AppSettings(theme = ThemeMode.LIGHT,
                lightBackground = photo.copy(fit = WallpaperFit.CUSTOM, zoom = 400))
            ui.setContent {
                SempliceTheme(settings, false) {
                    CompositionLocalProvider(LocalDraftId provides id) {
                        ThemeAlbum(images, settings, 0.dp, {}, {}, {}, {}, {})
                    }
                }
            }
            ui.onNodeWithTag("theme-current-LIGHT").performClick()
            ui.onNodeWithTag("theme-pages").performScrollToNode(hasTestTag("theme-page-GLOBAL"))
            ui.onNodeWithTag("theme-page-GLOBAL").performClick()
            val page = ui.onNodeWithTag("theme-full-GLOBAL-LIGHT", useUnmergedTree = true)
            ui.waitUntil(30_000) {
                val pixels = page.captureToImage().toPixelMap()
                val y = pixels.height / 3
                val region = pixels.width / 6 until pixels.width * 5 / 6
                region.any { pixels[it, y].red - pixels[it, y].blue > .6f } &&
                    region.any { pixels[it, y].blue - pixels[it, y].red > .6f }
            }
        }
    }

    @Test fun blurInADirectoryThumbnailScalesWithItsViewport() {
        withPattern(240, { if (it < 120) android.graphics.Color.RED else android.graphics.Color.BLUE }) { images, id, photo ->
            val settings = AppSettings(theme = ThemeMode.LIGHT, lightBackground = photo.copy(blur = 48))
            ui.setContent {
                SempliceTheme(settings, false) {
                    CompositionLocalProvider(LocalDraftId provides id) {
                        PageSample(images, settings.snapshot(), StylePage.GLOBAL, ThemePack.LIGHT,
                            Modifier.size(48.dp, 60.dp).testTag("blurred-thumbnail"), small = true)
                    }
                }
            }
            ui.waitUntil(30_000) {
                val pixels = ui.onNodeWithTag("blurred-thumbnail").captureToImage().toPixelMap()
                val y = pixels.height / 4
                pixels[pixels.width / 6, y].red > .85f && pixels[pixels.width * 5 / 6, y].red < .15f
            }
        }
    }

    @Test fun pageThumbnailLoadsItsOwnStagedPhotoWithoutChangingTheLibrary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graph = context.sempliceGraph
        val images = graph.themeImages
        val before = runBlocking { graph.settings.settings.first().snapshot() }
        val file = File.createTempFile("album-photo-", ".png", context.cacheDir)
        val token = UUID.randomUUID().toString()
        val color = 0xffac437c.toInt()
        try {
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val photo = runBlocking { images.stage(token, Uri.fromFile(file), null) }
            val settings = AppSettings(visual = VisualStyle(wallpapers = mapOf("TOOLS/LIGHT" to photo)),
                lightBackground = null)
            ui.setContent {
                SempliceTheme(settings, false) {
                    CompositionLocalProvider(LocalDraftId provides token) {
                        Row {
                            for (page in listOf(StylePage.SONGS, StylePage.TOOLS)) {
                                PageSample(images, settings.snapshot(), page, ThemePack.LIGHT,
                                    Modifier.size(100.dp, 150.dp).testTag("photo-$page"), small = true)
                            }
                        }
                    }
                }
            }
            fun colorAt(page: StylePage): Int {
                val pixels = ui.onNodeWithTag("photo-$page").captureToImage().toPixelMap()
                return pixels[pixels.width / 6, pixels.height / 4].toArgb()
            }
            ui.waitUntil(30_000) { colorAt(StylePage.TOOLS) == color }
            assertEquals(themePalette(false).background.toArgb(), colorAt(StylePage.SONGS))
        } finally {
            runBlocking { images.discardDraft(token) }
            file.delete()
        }
        assertEquals(before, runBlocking { graph.settings.settings.first().snapshot() })
    }

    @Test fun allPagesPreviewTheSavedStyleAndApplyOnlyOnConfirmation() {
        val images = InstrumentationRegistry.getInstrumentation().targetContext.sempliceGraph.themeImages
        val light = 0xffe8c074.toInt()
        val dark = 0xff193951.toInt()
        val style = VisualStyle(globalWallpaper = true, playerBackgrounds = mapOf(
            "LIGHT" to PlayerBackground(BackgroundSource.SOLID, light),
            "DARK" to PlayerBackground(BackgroundSource.SOLID, dark)))
        val preset = ThemePreset("gallery", "Aria", AppSettings(theme = ThemeMode.LIGHT, visual = style).snapshot())
        val settings = AppSettings(visual = VisualStyle(), themePresets = listOf(preset))
        val applied = mutableListOf<String>()
        ui.setContent {
            SempliceTheme(settings, false) {
                ThemeAlbum(images, settings, 0.dp, {}, {}, {}, {}, { applied += it })
            }
        }
        fun openPreset() {
            ui.onNodeWithTag("theme-presets").performScrollToNode(hasTestTag("theme-apply:gallery"))
            ui.onNodeWithTag("theme-apply:gallery").performClick()
        }
        openPreset()
        val grid = ui.onNodeWithTag("theme-pages")
        for (page in StylePage.entries) {
            grid.performScrollToNode(hasTestTag("theme-page-$page"))
            ui.onNodeWithTag("theme-page-$page").assertIsDisplayed()
        }
        grid.performScrollToNode(hasTestTag("theme-page-PLAYER"))
        ui.onNodeWithTag("theme-page-PLAYER").performClick()
        fun checkBackdrop(expected: Int) {
            val pixels = ui.onNodeWithTag("theme-zoom").captureToImage().toPixelMap()
            val color = pixels[pixels.width / 6, pixels.height / 3].toArgb()
            for (shift in listOf(0, 8, 16)) {
                assertEquals(((expected shr shift) and 255).toDouble(), ((color shr shift) and 255).toDouble(), 2.0)
            }
        }
        checkBackdrop(light)
        ui.onNodeWithTag("background-pack-DARK").performClick()
        checkBackdrop(dark)
        ui.onNodeWithTag("theme-zoom").performTouchInput { swipeLeft() }
        ui.onNodeWithTag("theme-full-LYRICS-DARK", useUnmergedTree = true).assertIsDisplayed()
        checkBackdrop(dark)
        Espresso.pressBack()
        ui.onNodeWithTag("theme-pages").assertIsDisplayed()
        Espresso.pressBack()
        ui.onNodeWithTag("theme-album").assertDoesNotExist()
        ui.runOnIdle { assertEquals(emptyList<String>(), applied) }
        openPreset()
        ui.onNodeWithTag("theme-confirm").performClick()
        ui.runOnIdle { assertEquals(listOf("gallery"), applied) }
    }
}
