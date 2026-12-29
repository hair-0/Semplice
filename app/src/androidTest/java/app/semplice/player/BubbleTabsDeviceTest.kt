package app.semplice.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.BubbleTabs
import app.semplice.player.design.ChoicePill
import app.semplice.player.design.LibraryCategories
import app.semplice.player.design.LiquidTabBar
import app.semplice.player.design.LocalDecorativeAccent
import app.semplice.player.design.PillAction
import app.semplice.player.design.ScriptText
import app.semplice.player.design.SempliceTheme
import app.semplice.player.design.Tab
import app.semplice.player.design.TabAppearance
import app.semplice.player.library.LibraryCategory
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BubbleTabsDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun dragCommitsOnceOnReleaseAndDoesNotChangeSelectionWhenCancelled() {
        var selected by mutableIntStateOf(0)
        var calls = 0
        var enabled by mutableStateOf(true)
        ui.setContent {
            SempliceTheme(AppSettings(), false) {
                BubbleTabs(listOf("Today", "近七天", "Month"),selected,enabled) { selected = it; calls++ }
            }
        }
        ui.onNodeWithTag("bubble-tab-frame").assertDoesNotExist()
        val row = ui.onNodeWithTag("bubble-tabs")
        row.performTouchInput {
            down(Offset(width * .15f,centerY))
            moveTo(Offset(width * .55f,centerY))
            moveTo(Offset(width * .88f,centerY))
        }
        ui.runOnIdle { assertEquals(0, calls) }
        row.performTouchInput { up() }
        ui.onNodeWithText("Month").assertIsSelected()
        ui.runOnIdle { assertEquals(1,calls) }
        row.performTouchInput {
            down(Offset(width * .86f,centerY))
            moveTo(Offset(width * .3f,centerY))
            cancel()
        }
        ui.runOnIdle { assertEquals(1,calls); enabled = false }
        row.performTouchInput { swipeLeft() }
        ui.onNodeWithText("Month").assertIsSelected().assertIsNotEnabled()
        ui.runOnIdle { assertEquals(1,calls) }
    }

    @Test fun naturalWidthsSupportRtlAndButtonsRemainAccessibleWithoutAnimations() {
        var selected by mutableIntStateOf(0)
        val labels = listOf("曲库助手", "提示词", "编辑流程")
        ui.setContent {
            SempliceTheme(AppSettings(),false) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    BubbleTabs(labels, selected, framed = true) { selected = it }
                }
            }
        }
        ui.onNodeWithText(labels.first()).assertIsSelected()
        ui.onNodeWithTag("bubble-tabs").performTouchInput { swipeLeft() }
        ui.onNodeWithText(labels.last()).assertIsSelected()
        ui.onNodeWithText(labels[1]).performClick().assertIsSelected()
    }

    @Test fun longLabelsWrapAndAllOptionsRemainVisibleAtLargeFontSizes() {
        var selected by mutableIntStateOf(0)
        val labels = listOf("Library assistant", "Edit workflow", "Recommendations", "Last month")
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 130),false) {
                Box(Modifier.width(216.dp)) { BubbleTabs(labels,selected) { selected = it } }
            }
        }
        labels.forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onNodeWithText(labels.last()).performClick()
        ui.onNodeWithText(labels.last()).assertIsSelected().assertIsDisplayed()
        ui.runOnIdle { selected = 0 }
        ui.onNodeWithText(labels.first()).assertIsDisplayed()
    }

    @Test fun aSingleLibraryFrameEnclosesAllRowsOnNarrowScreens() {
        var selected by mutableStateOf(LibraryCategory.ALBUMS)
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 130), false) {
                Box(Modifier.width(260.dp)) {
                    LibraryCategories(LibraryCategory.entries, selected) { selected = it }
                }
            }
        }
        ui.onNodeWithTag("bubble-tab-frame").assertHeightIsAtLeast(96.dp)
        for (tab in LibraryCategory.entries) {
            ui.onNodeWithTag("library-" + tab.name).assertIsDisplayed()
                .assert(hasAnyAncestor(hasTestTag("bubble-tab-frame")))
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        ui.onNodeWithTag("library-PLAYLISTS").performClick().assertIsSelected()
    }

    @Test fun selectedLabelStaysWhiteAndDropsOnlyItsOwnPhotoShadow() {
        val wallpaper = ThemeBackground("a".repeat(32) + ".png", visibility = 100)
        ui.setContent {
            SempliceTheme(AppSettings(theme = ThemeMode.LIGHT, lightBackground = wallpaper), false) {
                CompositionLocalProvider(LocalDecorativeAccent provides Color(0xFFFFF28A)) {
                    Box(Modifier.width(240.dp).background(Color.Black)) {
                        BubbleTabs(listOf("Bold", "Other"), 0, itemTag = { "chip-$it" }) {}
                    }
                }
            }
        }
        fun style(label: String) = mutableListOf<TextLayoutResult>().also { results ->
            ui.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        }.single().layoutInput.style
        assertEquals(0f, style("Bold").shadow?.color?.alpha ?: 0f, 0f)
        assertTrue((style("Other").shadow?.color?.alpha ?: 0f) > 0f)
        val pixels = ui.onNodeWithTag("chip-0").captureToImage().toPixelMap()
        val ink = (pixels.height / 4 until pixels.height * 3 / 4).any { y ->
            (pixels.width / 4 until pixels.width * 3 / 4).any { x -> pixels[x, y].luminance() > .85f }
        }
        assertTrue("Expected white type over the darkened yellow fill", ink)
        assertTrue(pixels[pixels.width / 5, pixels.height / 2].luminance() in 0.16f..0.19f)
    }

    @Test fun playlistsUseAnAccentLineAndTextWithNoFillEvenWhenDragged() {
        var selected by mutableIntStateOf(0)
        val accent = Color(0xff174fad)
        ui.setContent {
            SempliceTheme(AppSettings(theme = ThemeMode.LIGHT), false) {
                CompositionLocalProvider(LocalDecorativeAccent provides accent) {
                    Box(Modifier.width(260.dp).background(Color.White)) {
                        BubbleTabs(listOf("本地歌单", "收藏歌单"), selected,
                            itemTag = { "list-$it" }, appearance = TabAppearance.PLAYLIST) { selected = it }
                    }
                }
            }
        }
        fun check(index: Int) {
            val tab = ui.onNodeWithTag("list-$index").assertIsSelected()
            val bounds = tab.fetchSemanticsNode().boundsInRoot
            val line = ui.onNodeWithTag("playlist-underline").assertHeightIsEqualTo(2.dp)
                .fetchSemanticsNode().boundsInRoot
            assertEquals(bounds.center.x, line.center.x, 2f)
            assertTrue(line.width in (bounds.width * .18f)..(bounds.width * .9f))
            val pixels = tab.captureToImage().toPixelMap()
            val middle = pixels.height / 2
            assertTrue(pixels[6, middle].luminance() > .97f)
            assertTrue((pixels.width / 4 until pixels.width * 3 / 4).any { x ->
                (middle - 5..middle + 5).any { y -> pixels[x, y].blue > pixels[x, y].red + .25f }
            })
            assertTrue((pixels.height * 4 / 5 until pixels.height).any { y ->
                pixels[pixels.width / 2, y].luminance() < .2f
            })
        }
        ui.onNodeWithTag("bubble-tab-frame").assertDoesNotExist()
        check(0)
        ui.onNodeWithTag("bubble-tabs").performTouchInput { swipeRight() }
        check(1)
        ui.onNodeWithTag("bubble-tabs").performTouchInput {
            down(Offset(width * .8f, centerY))
            moveTo(Offset(width * .25f, centerY))
            cancel()
        }
        check(1)
    }

    @Test fun exploreUsesLargerLabelsAndAContinuousRimWithoutChangingOtherGroups() {
        val labels = listOf("全部", "曲库", "统计", "外部")
        ui.setContent {
            SempliceTheme(AppSettings(theme = ThemeMode.LIGHT, fontPercent = 100), false) {
                CompositionLocalProvider(LocalDecorativeAccent provides Color(0xff174fad)) {
                    Column(Modifier.width(232.dp).background(Color.White)) {
                        BubbleTabs(labels, 0, itemTag = { "discover-$it" }, appearance = TabAppearance.DISCOVER) {}
                        BubbleTabs(listOf("Normal", "Other"), 0) {}
                    }
                }
            }
        }
        fun size(label: String) = mutableListOf<TextLayoutResult>().also { results ->
            ui.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        }.single().layoutInput.style.fontSize.value
        assertEquals(16f, size("全部"), .05f)
        assertEquals(14f, size("Normal"), .05f)
        val tabs = labels.indices.map { ui.onNodeWithTag("discover-$it").assertIsDisplayed() }
        assertEquals(1, tabs.map { it.fetchSemanticsNode().boundsInRoot.top }.distinct().size)
        val pixels = tabs.first().captureToImage().toPixelMap()
        for (x in pixels.width * 2 / 5..pixels.width * 3 / 5) {
            val border = (0 until pixels.height / 4).first { y -> pixels[x, y].luminance() < .93f }
            assertTrue(pixels[x, border].luminance() > pixels[x, pixels.height / 4].luminance() + .05f)
        }
    }

    @Test fun bottomBarKeepsWhiteGlyphAndLabelUntilTheFingerClearsThePill() {
        val settings = AppSettings(theme = ThemeMode.DARK, visual = VisualStyle(pillColor = 0xFF17DCD9.toInt()))
        ui.setContent {
            SempliceTheme(settings, false) {
                Box(Modifier.width(320.dp).background(Color.Black)) {
                    LiquidTabBar(Tab.Songs, null, remember { mutableStateOf(Offset.Zero) }, { 0f }, false) { _, _ -> }
                }
            }
        }
        val tab = ui.onNodeWithTag("tab-Songs")
        fun assertInk(pressed: Boolean) {
            val pixels = tab.captureToImage().toPixelMap()
            val w = pixels.width
            val h = pixels.height
            fun hasInk(ys: IntRange) = ys.any { y ->
                (w / 4 until w * 3 / 4).any { x ->
                    val color = pixels[x, y]
                    if (pressed) color.red < .3f && color.green > .65f && color.blue > .65f
                    else color.red > .8f && color.green > .8f && color.blue > .8f
                }
            }
            assertTrue("Bottom icon, pressed=$pressed", hasInk(h / 8 until h / 2))
            assertTrue("Bottom label, pressed=$pressed", hasInk(h * 9 / 16 until h * 7 / 8))
        }
        assertInk(false)
        tab.performTouchInput { down(center) }
        assertInk(true)
        tab.performTouchInput { cancel() }
        assertInk(false)
        tab.assertIsSelected()
    }

    @Test fun longControlsKeepACompleteRimAndTransparentInteriorInBothThemes() {
        var dark by mutableStateOf(false)
        ui.setContent {
            SempliceTheme(AppSettings(theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT), false) {
                Column(Modifier.background(if (dark) Color.Black else Color.White).padding(6.dp)) {
                    ChoicePill("自动增强", false, {}, Modifier.fillMaxWidth().testTag("option"))
                    ChoicePill("高对比度", true, {}, Modifier.fillMaxWidth().testTag("selected"))
                    PillAction({}, Modifier.fillMaxWidth().testTag("action")) { ScriptText("Apply") }
                }
            }
        }
        for (night in listOf(false, true)) {
            ui.runOnIdle { dark = night }
            val base = if (night) 0f else 1f
            for (id in listOf("option", "selected", "action")) {
                val pixels = ui.onNodeWithTag(id).captureToImage().toPixelMap()
                val w = pixels.width
                val h = pixels.height
                fun edge(x: Int, y: Int) = abs(pixels[x, y].luminance() - base) > .06f
                for (x in listOf(w / 4, w / 2, w * 3 / 4)) {
                    assertTrue("Top $id at $x", (0..2).any { edge(x, it) })
                    assertTrue("Bottom $id at $x", (0..2).any { edge(x, h - 1 - it) })
                }
                assertTrue("Left $id", (0..2).any { edge(it, h / 2) })
                assertTrue("Right $id", (0..2).any { edge(w - 1 - it, h / 2) })
                assertEquals(base, pixels[w / 8, h / 2].luminance(), .02f)
            }
        }
    }
}
