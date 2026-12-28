package app.semplice.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemeMode
import app.semplice.player.design.SempliceTheme
import app.semplice.player.design.Tab
import app.semplice.player.design.deferEmptyPagerMeasure
import app.semplice.player.design.AlphabetRail
import app.semplice.player.design.CenterRow
import app.semplice.player.design.GlassAlert
import app.semplice.player.design.SongZoom
import app.semplice.player.design.gridZoom
import app.semplice.player.design.libraryCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import app.semplice.player.design.rememberCenterRow
import app.semplice.player.design.songZoom
import app.semplice.player.design.waitForSongPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class LibraryInteractionTest {
    @get:Rule val ui = createComposeRule()

    @Test fun emptyViewportKeepsTheCurrentTabAndAllowsAccessibleNavigationAfterResize() {
        val pager = PagerState(currentPage = Tab.Search.ordinal) { Tab.entries.size }
        var width by mutableStateOf(260.dp)
        var measuredWidth = -1
        ui.setContent {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.width(width).height(128.dp)
                        .onSizeChanged { measuredWidth = it.width }
                        .testTag("viewport").deferEmptyPagerMeasure(),
                    key = { Tab.entries[it].name }
                ) { page ->
                    Box(Modifier.fillMaxSize().testTag("page-$page"))
                }
            }
        }
        ui.runOnIdle {
            assertEquals(Tab.Search.ordinal, pager.settledPage)
            width = 0.dp
        }
        ui.runOnIdle {
            // The skipped pager has no semantic bounds. Read the actual host width instead.
            assertEquals(0, measuredWidth)
            assertEquals(Tab.Search.ordinal, pager.settledPage)
            width = 210.dp
        }
        ui.runOnIdle { assertEquals(Tab.Search.ordinal, pager.settledPage) }
        ui.onNodeWithTag("page-2").assertIsDisplayed()
        ui.onNodeWithTag("viewport").performScrollToIndex(Tab.Settings.ordinal)
        ui.onNodeWithTag("page-3").assertIsDisplayed()
        ui.onNodeWithTag("viewport").performTouchInput { swipeRight() }
        ui.onNodeWithTag("page-2").assertIsDisplayed()
    }

    @Test fun compactAlphabetRailUsesOneHitTargetForEachDisplayedLetter() {
        var current by mutableStateOf("A")
        val labels = listOf("0") + ('A'..'Z').map(Char::toString) + "#"
        val positions = labels.withIndex().associate { it.value to it.index }
        val jumps = mutableListOf<Int>()
        ui.setContent {
            Box(Modifier.size(100.dp, 312.dp)) {
                AlphabetRail(positions, { current = labels[it]; jumps += it }, current = current)
            }
        }
        for (letter in listOf("A", "0", "Z", "#")) {
            ui.onNodeWithTag("alphabet-letter-$letter").performTouchInput { click(center) }
            ui.runOnIdle { assertEquals(letter, labels[jumps.last()]) }
        }
        ui.onNodeWithTag("alphabet-index").performTouchInput {
            down(Offset(centerX, height - 1f))
            moveTo(center)
            moveTo(Offset(centerX, 1f))
            up()
        }
        ui.runOnIdle {
            assertEquals(0, jumps.last())
            assertTrue(jumps.any { it in 9..16 })
        }
    }

    @Test fun gridPinchChangesColumnsWithoutTappingOrZoomingHeaders() {
        var saved = 65
        var taps = 0
        ui.setContent {
            val grid = rememberLazyGridState()
            val zoom = remember { SongZoom(65, 0) }
            LazyVerticalGrid(libraryCells(zoom.height), Modifier.size(300.dp, 360.dp)
                .testTag("scaled-grid").gridZoom(grid, zoom, true) { saved = it }, state = grid) {
                items(120, key = { it }) { Box(Modifier.aspectRatio(1f).clickable { taps++ }.testTag("tile-" + it)) }
            }
        }
        // LazyVerticalGrid distributes spare physical pixels across columns at fractional densities.
        fun assertFullRow(first: Int, columns: Int) {
            val width = ui.onNodeWithTag("scaled-grid").fetchSemanticsNode().size.width
            val cells = (first until first + columns).map {
                ui.onNodeWithTag("tile-" + it).fetchSemanticsNode()
            }
            assertEquals(1, cells.map { it.positionInRoot.y }.distinct().size)
            assertEquals(width, cells.sumOf { it.size.width })
            assertTrue(cells.maxOf { it.size.width } - cells.minOf { it.size.width } <= 1)
        }
        assertFullRow(0, 2)
        ui.onNodeWithTag("scaled-grid").performTouchInput {
            val middle = Offset(width * .34f, height * .55f)
            val start = Offset(0f, height * .3f)
            val end = Offset(0f, height * .1f)
            pinch(middle - start, middle - end, middle + start, middle + end)
        }
        ui.runOnIdle { assertEquals(48, saved); assertEquals(0, taps) }
        assertFullRow(3, 3)
    }

    @Test fun zoomResizesRowsWithoutClickingAndRespectsDisable() {
        val enabled = mutableStateOf(true)
        var saved = 65
        var played = 0
        ui.setContent {
            val list = rememberLazyListState()
            val zoom = remember { SongZoom(65) }
            LazyColumn(Modifier.size(260.dp, 270.dp).testTag("list")
                .songZoom(list, zoom, enabled.value) { saved = it }, state = list) {
                items(60, key = { "track:$it" }) {
                    Box(Modifier.height(zoom.height.dp).fillMaxWidth().clickable { played++ })
                }
            }
        }
        fun resize(inward: Boolean) = ui.onNodeWithTag("list").performTouchInput {
            val middle = Offset(width * .4f, height * .5f)
            val long = Offset(0f, height * .32f)
            val short = Offset(0f, height * .12f)
            val start = if (inward) long else short
            val end = if (inward) short else long
            pinch(middle - start, middle - end, middle + start, middle + end)
        }
        ui.onNodeWithTag("list").performTouchInput {
            down(0, Offset(width * .4f, height * .2f))
            down(1, Offset(width * .4f, height * .8f))
            moveTo(1, Offset(width * .4f, height * .4f))
            cancel()
        }
        ui.runOnIdle { assertEquals(65, saved); assertEquals(0, played) }
        resize(true)
        ui.runOnIdle { assertEquals(48, saved); assertEquals(0, played) }
        resize(false)
        ui.runOnIdle { assertEquals(88, saved); assertEquals(0, played); enabled.value = false }
        resize(true)
        ui.runOnIdle { assertEquals(88, saved) }
    }

    @Test fun aDragInterruptsOnlyOneZoomCorrection() {
        lateinit var list: LazyListState
        lateinit var zoom: SongZoom
        lateinit var scope: CoroutineScope
        val dragging = CompletableDeferred<Unit>()
        ui.setContent {
            scope = rememberCoroutineScope()
            list = rememberLazyListState()
            zoom = remember { SongZoom(65) }
            LazyColumn(Modifier.size(260.dp, 270.dp).songZoom(list, zoom, true) {}, state = list) {
                items(60, key = { "track:$it" }) { Box(Modifier.height(zoom.height.dp).fillMaxWidth()) }
            }
        }
        ui.runOnIdle {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                list.scroll(MutatePriority.UserInput) { dragging.await() }
            }
            assertTrue(zoom.anchorAt(list, list.layoutInfo.viewportSize.height / 2f))
            zoom.height = 70f
        }
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle { dragging.complete(Unit) }
        ui.runOnIdle { zoom.height = 80f }
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle { assertTrue(list.firstVisibleItemScrollOffset > 0) }
    }

    @Test fun returningFromSearchKeepsSavedOffsetUntilPagingIsReady() {
        val searching = mutableStateOf(false)
        val loading = mutableStateOf(false)
        lateinit var list: LazyListState
        ui.setContent {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(if (searching.value) "search" else "all") {
                val state = rememberLazyListState()
                list = state
                val count = if (loading.value) 0 else 120
                val refresh = if (loading.value) LoadState.Loading else LoadState.NotLoading(false)
                if (!state.waitForSongPage(refresh, count, jumping = false)) {
                    LazyColumn(Modifier.size(260.dp, 300.dp).testTag("songs"), state = state) {
                        items(2) { Box(Modifier.height(60.dp).fillMaxWidth()) }
                        items(count, key = { "track:$it" }) { Box(Modifier.height(60.dp).fillMaxWidth()) }
                    }
                }
            }
        }
        ui.onNodeWithTag("songs").performScrollToIndex(90)
        ui.runOnIdle { list.requestScrollToItem(90, 9) }
        ui.runOnIdle { searching.value = true }
        ui.runOnIdle { loading.value = true; searching.value = false }
        ui.onNodeWithTag("songs").assertDoesNotExist()
        ui.runOnIdle { loading.value = false }
        ui.runOnIdle { assertEquals(90, list.firstVisibleItemIndex); assertEquals(9, list.firstVisibleItemScrollOffset) }
    }

    @Test fun pendingLocateSurvivesPlayerBarRemeasurement() {
        lateinit var center: CenterRow
        lateinit var scope: CoroutineScope
        val covered = mutableStateOf(0.dp)
        val ready = mutableStateOf(false)
        ui.setContent {
            scope = rememberCoroutineScope()
            val list = rememberLazyListState()
            center = rememberCenterRow(list, covered.value)
            LazyColumn(Modifier.size(260.dp, 300.dp).testTag("queue"), state = list,
                contentPadding = center.padding(covered.value)) {
                val prefix = if (ready.value) "track" else "placeholder"
                items(20, key = { "$prefix:$it" }) { i ->
                    Box(Modifier.height(60.dp).fillMaxWidth().testTag("row-$i"))
                }
            }
        }
        val original = ui.runOnIdle { center }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { scope.launch { center.center(10, "track:10") } }
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle { covered.value = 60.dp }
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle { assertSame(original, center); ready.value = true }
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle { assertEquals("track:10", center.highlight); covered.value = 90.dp }
        ui.mainClock.advanceTimeBy(100)
        val bounds = ui.onNodeWithTag("queue").fetchSemanticsNode().boundsInRoot
        val item = ui.onNodeWithTag("row-10").fetchSemanticsNode().boundsInRoot
        assertTrue(abs(item.center.y - bounds.top - .35f * bounds.height) <= bounds.height * 2f / 300f)
        ui.mainClock.autoAdvance = true
    }

    @Test fun centersFirstAndLastRowsAboveMiniPlayer() {
        lateinit var center: CenterRow
        lateinit var scope: CoroutineScope
        ui.setContent {
            scope = rememberCoroutineScope()
            val state = rememberLazyListState()
            center = rememberCenterRow(state, 60.dp)
            LazyColumn(Modifier.size(260.dp, 300.dp).testTag("queue"), state = state, contentPadding = center.padding(60.dp)) {
                items(24, key = { "entry-$it" }) { index ->
                    Box(Modifier.height(if (index % 2 == 0) 60.dp else 76.dp).fillMaxWidth().testTag("row-$index"))
                }
            }
        }
        listOf(0, 23, 10).forEach { i ->
            ui.runOnIdle { scope.launch { center.center(i, "entry-$i") } }
            ui.waitForIdle()
            val bounds = ui.onNodeWithTag("queue").fetchSemanticsNode().boundsInRoot
            val item = ui.onNodeWithTag("row-$i").fetchSemanticsNode().boundsInRoot
            assertTrue(abs(item.center.y - bounds.top - .40f * bounds.height) <= bounds.height * 2f / 300f)
        }
    }

    @Test fun liquidDialogKeepsTextReadableOverAnOppositeColorInBothThemes() {
        var dark by mutableStateOf(false)
        ui.setContent {
            SempliceTheme(AppSettings(theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT), false) {
                Box(Modifier.fillMaxSize().background(if (dark) Color.White else Color.Black))
                GlassAlert({}, confirmButton = { Text("Confirm") }, text = {
                    Box(Modifier.fillMaxWidth().height(72.dp).testTag("reading-area"))
                })
            }
        }
        for (night in listOf(false, true)) {
            ui.runOnIdle { dark = night }
            val samples = ui.onNodeWithTag("reading-area").captureToImage().toPixelMap()
            for (y in listOf(samples.height / 4, samples.height / 2, 3 * samples.height / 4)) {
                val pixel = samples[samples.width / 2, y]
                // PixelCopy reads only the dialog. Zero alpha could expose the song
                // title underneath even if the system claims to support window blur.
                assertTrue(pixel.alpha >= .99f)
                val luminance = pixel.luminance()
                val contrast = if (night) 1.05f / (luminance + .05f) else (luminance + .05f) / .05f
                assertTrue("Dialog contrast $contrast", contrast >= 4.5f)
            }
        }
    }

    @Test fun glassAlertKeepsFooterVisibleWithALongNestedList() {
        ui.setContent {
            GlassAlert({}, title = { Text("Library") }, text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("items")) {
                    items(200) { Text("Song $it", Modifier.height(48.dp)) }
                }
            }, confirmButton = { TextButton({}, Modifier.testTag("done")) { Text("Done") } })
        }
        ui.onNodeWithTag("items").performScrollToIndex(150)
        ui.onNodeWithTag("done").assertIsDisplayed()
    }
}
