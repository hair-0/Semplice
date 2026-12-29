package app.semplice.player

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ContrastMode
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.DetailPanel
import app.semplice.player.design.GlassMenu
import app.semplice.player.design.PanelSettings
import app.semplice.player.design.SempliceTheme
import app.semplice.player.design.contrastRatio
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class PanelSettingsDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun largeTypeKeepsBothSlidersAndResetReachable() {
        val initial = VisualStyle(panelOpacity = 80, panelFrost = 35)
        var saved: Pair<Int, Int>? = null
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SempliceTheme(AppSettings(visual = initial, fontPercent = 150), false) {
                    PanelSettings(initial) { opacity, blur -> saved = opacity to blur }
                }
            }
        }
        ui.onNodeWithTag("panel-settings").performClick()
        for (tag in listOf("panel-opacity", "panel-frost")) {
            ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(24.dp)
                .performSemanticsAction(SemanticsActions.SetProgress) { it(72f) }
        }
        ui.onNodeWithTag("panel-reset").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithTag("panel-apply").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(92 to 65, saved) }
    }

    @Test fun slidersPreviewBeforeSavingAndCancelDiscardsBothValues() {
        var saved by mutableStateOf(VisualStyle(panelOpacity = 83, panelFrost = 45))
        var writes = 0
        ui.setContent {
            SempliceTheme(AppSettings(visual = saved), false) {
                PanelSettings(saved) { opacity, blur ->
                    saved = saved.copy(panelOpacity = opacity, panelFrost = blur)
                    writes++
                }
            }
        }
        fun adjust(tag: String, percent: Int) {
            ui.onNodeWithTag(tag).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(percent.toFloat()) }
            ui.onNodeWithText("$percent%").assertExists()
        }
        val open = ui.onNodeWithTag("panel-settings")
        open.performClick()
        ui.onNodeWithTag("panel-preview").assertIsDisplayed()
        adjust("panel-opacity", 74)
        adjust("panel-frost", 0)
        ui.onNodeWithTag("panel-cancel").performClick()
        ui.runOnIdle { assertEquals(0, writes) }
        open.performClick()
        ui.onNodeWithText("83%").assertExists()
        ui.onNodeWithText("45%").assertExists()
        ui.onNodeWithTag("panel-reset").performScrollTo().performClick()
        ui.onNodeWithTag("panel-apply").performClick()
        ui.runOnIdle {
            assertEquals(1, writes)
            assertEquals(92, saved.panelOpacity)
            assertEquals(65, saved.panelFrost)
        }
    }

    @Test fun realPopupAndDetailWindowsBlockUnderlyingTextInBothThemes() {
        var menu by mutableStateOf(false)
        var night by mutableStateOf(false)
        var style by mutableStateOf(VisualStyle())
        var marker by mutableStateOf(Color.Magenta)
        lateinit var region: LayoutCoordinates
        ui.setContent {
            SempliceTheme(AppSettings(theme = if (night) ThemeMode.DARK else ThemeMode.LIGHT, visual = style), false) {
                val paper = if (night) Color.White else Color.Black
                Box(Modifier.fillMaxSize().background(paper)) {
                    Text("Album 歌曲    00:00     Artist  01     ".repeat(200), color = if (night) Color.Black else Color.White)
                    val sample: @Composable () -> Unit = {
                        Box(Modifier.fillMaxWidth().height(64.dp).testTag("readable-area")
                            .onGloballyPositioned { region = it }) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(.2f).background(marker))
                        }
                    }
                    if (menu) Box(Modifier.align(Alignment.Center).size(48.dp)) {
                        GlassMenu(true, {}) { sample() }
                    } else DetailPanel("Cover display", {}) { sample() }
                }
            }
        }
        for (popup in listOf(false, true)) for (dark in listOf(false, true)) {
            for (appearance in listOf(
                VisualStyle(),
                VisualStyle(material = SurfaceMaterial.FROSTED, panelOpacity = 50, efficientGlass = true),
                VisualStyle(panelOpacity = 50, contrastMode = ContrastMode.HIGH),
            )) {
                ui.runOnIdle {
                    menu = popup
                    night = dark
                    style = appearance
                    marker = if (marker == Color.Magenta) Color.Green else Color.Magenta
                }
                ui.onNodeWithTag("readable-area").assertIsDisplayed()
                // Popup windows cannot be sampled with ordinary Activity PixelCopy. Check the
                // composed display, using the coloured block to wait for the new window/frame.
                ui.waitUntil(60_000) {
                    val points = ui.runOnIdle {
                        val width = region.size.width
                        val height = region.size.height
                        listOf(region.localToScreen(Offset(width * .1f, height * .5f))) +
                            (3..8).flatMap { x -> (2..8).map { y ->
                                region.localToScreen(Offset(width * x / 10f, height * y / 10f))
                            } }
                    }
                    val pixels = screenSamples(points) ?: return@waitUntil false
                    val stamp = pixels.first()
                    if (abs(stamp.red - marker.red) > .1f || abs(stamp.green - marker.green) > .1f) {
                        false
                    } else {
                        val samples = pixels.drop(1)
                        val contrast = samples.minOf { contrastRatio(it.luminance(), if (dark) 1f else 0f) }
                        assertTrue("popup=$popup dark=$dark contrast=$contrast", contrast >= 4.5f)
                        // Large variation would indicate the letters underneath are leaking through.
                        for (channel in listOf<(Color) -> Float>({ it.red }, { it.green }, { it.blue })) {
                            val range = samples.maxOf(channel) - samples.minOf(channel)
                            assertTrue("popup=$popup dark=$dark interference=$range", range < .18f)
                        }
                        true
                    }
                }
            }
        }
    }

    private fun screenSamples(points: List<Offset>): List<Color>? {
        // A cold software emulator may still be binding its accessibility service.
        // Retry a missing frame, never a contrast or interference assertion.
        val automation = try { InstrumentationRegistry.getInstrumentation().uiAutomation }
        catch (error: RuntimeException) {
            if (error.cause is java.util.concurrent.TimeoutException) return null
            throw error
        }
        val shot = automation.takeScreenshot() ?: return null
        val image = if (shot.config == Bitmap.Config.HARDWARE)
            checkNotNull(shot.copy(Bitmap.Config.ARGB_8888, false)) else shot
        return try {
            points.map { Color(image.getPixel(it.x.roundToInt(), it.y.roundToInt())) }
        } finally {
            if (image !== shot) image.recycle()
            shot.recycle()
        }
    }
}
