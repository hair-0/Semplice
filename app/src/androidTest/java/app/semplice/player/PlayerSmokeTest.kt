package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.onRoot
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.library.Track
import app.semplice.player.library.TrackOrder
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemePack
import app.semplice.player.data.VisualStyle
import app.semplice.player.library.LibraryCategory
import app.semplice.player.playback.PlaybackService
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.sessionCoverLoader
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.bilibiliPage
import app.semplice.player.plugins.biliTrackId
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<PlayerActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph
    private var playerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val media = mutableListOf<Uri>()
    private val createdPlaylists = mutableListOf<Long>()
    private var synthetic = false

    @After
    fun cleanFixtures() {
        playerFuture?.let { pending ->
            compose.runOnIdle {
                controller?.pause()
                if (media.isNotEmpty()) controller?.clearMediaItems()
                MediaController.releaseFuture(pending)
            }
        }
        runBlocking(Dispatchers.IO) {
            for (id in createdPlaylists) graph.library.deletePlaylist(id)
            if (synthetic) {
                graph.db.openHelper.writableDatabase.execSQL("DELETE FROM tracks WHERE id LIKE 'qa-synthetic-%'")
            }
            for (uri in media) context.contentResolver.delete(uri, null, null)
            if (media.isNotEmpty() || synthetic) graph.library.refreshNow()
        }
    }

    @Test fun nativeBottomBarUsesTheCorrectRenderingPath() {
        val preferred = if (Build.VERSION.SDK_INT >= 33) "glass-bottom" else if (Build.VERSION.SDK_INT >= 31) "frosted-bottom" else "solid-bottom"
        waitForTag(preferred)
        compose.onNodeWithTag("tab-Songs").assertIsSelected()
        compose.onNodeWithTag("tab-Library").assertIsDisplayed()
        dragFromSongsToSearch()
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                compose.onNodeWithTag("tab-Settings").performClick()
                compose.onNodeWithTag("settings-open-THEME").performClick()
                val settings = compose.onNodeWithTag("settings-THEME")
                settings.performScrollToNode(hasTestTag("material-SOLID"))
                // The material picker is horizontal and the floating bottom bar overlays the
                // outer list. Bring the actual touch target clear of both clipped edges.
                val solid = compose.onNodeWithTag("material-SOLID").performScrollTo()
                val viewport = settings.fetchSemanticsNode().boundsInRoot
                val delta = solid.fetchSemanticsNode().boundsInRoot.center.y - viewport.center.y
                if (delta > 0f) settings.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
                solid.assertIsDisplayed().performClick()
                compose.onNodeWithTag("tab-Settings").assertIsSelected()
                compose.waitUntil(10_000) {
                    runBlocking { graph.settings.settings.first().material == app.semplice.player.data.SurfaceMaterial.SOLID }
                }
                waitForTag("solid-bottom")
                compose.onNodeWithTag("tab-Songs").performClick()
                dragFromSongsToSearch()
            } finally {
                runBlocking { graph.settings.setGlass(true) }
            }
        }
    }

    @Test fun swipingThePageAndTappingTheDockKeepTheSameSelection() {
        waitForTag("song-list")
        compose.onNodeWithTag("song-list").performTouchInput { swipeLeft() }
        waitForSelectedTab("Library")
        compose.onNodeWithTag("tab-Library").assertIsSelected()
        compose.onNodeWithTag("tab-Settings").performTouchInput { click() }
        waitForSelectedTab("Settings")
        compose.onNodeWithTag("tab-Settings").assertIsSelected()
        compose.onNodeWithTag("settings-open-THEME").assertIsDisplayed()
        compose.onNodeWithTag("tab-Songs").performTouchInput { click() }
        compose.onNodeWithTag("song-list").assertIsDisplayed()
    }

    @Test fun localSearchUsesTitleArtistAlbumAndRestoresRowsAfterClosing() {
        val source = trackId(fixture("qa.wav", "audio/wav"))
        val other = trackId(fixture("qa.m4a", "audio/mp4"))
        runBlocking {
            graph.library.saveMetadata(source, app.semplice.player.library.TrackTags("Paper Moon 臺灣戀曲", "Quartet", "100%_Live"))
            graph.library.saveMetadata(other, app.semplice.player.library.TrackTags("Other song", "Other", "100abLive"))
        }
        compose.onNodeWithTag("songs-search").performClick()
        for (query in listOf("Paper Moon", "Quartet", "%_Live", "台湾恋曲", "臺灣戀曲")) {
            compose.onNodeWithTag("songs-search-input").performTextReplacement(query)
            waitForTag("track:" + source)
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("track:" + other).fetchSemanticsNodes().isEmpty() }
        }
        compose.onNodeWithTag("songs-search-input").performTextReplacement("definitely-missing-recording")
        compose.waitUntil(10_000) { compose.onAllNodesWithText(context.getString(R.string.local_search_empty)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(context.getString(R.string.clear_search)).performClick()
        waitForTag("track:" + other)
        compose.onNodeWithTag("songs-search-input").assertDoesNotExist()
    }

    @Test fun exploreDragIsCommittedOnlyOnSaveAndToolsRememberASingleCollapsedMode() {
        val original = runBlocking { graph.settings.settings.first() }
        val prefs = runBlocking { graph.settings.workflowPreferences.first() }
        val enabled = graph.aiTools.profiles.enabled.value
        val order = app.semplice.player.data.DiscoverModule.entries.toList()
        try {
            runBlocking { graph.settings.setModules(order, emptySet()); graph.aiTools.profiles.setEnabled(true) }
            compose.onNodeWithTag("tab-Search").performClick()
            val edit = context.getString(R.string.discover_edit)
            compose.onNodeWithContentDescription(edit).performClick()
            val handle = compose.onNodeWithTag("reorder-" + order.first().name)
            fun move() = handle.performTouchInput {
                down(center)
                moveTo(Offset(center.x, center.y + height * .4f), 24)
                moveTo(Offset(center.x, center.y + height * 1.4f), 64)
                up()
            }
            move()
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            assertEquals(order, runBlocking { graph.settings.settings.first().discoverOrder })
            compose.onNodeWithContentDescription(edit).performClick()
            move()
            compose.onNodeWithContentDescription(context.getString(R.string.save)).performClick()
            compose.waitUntil(10_000) { runBlocking { graph.settings.settings.first().discoverOrder[1] == order.first() } }
            compose.onNodeWithTag("discover-AI").performClick()
            waitForTag("workflow-mode")
            compose.onNodeWithText(context.getString(R.string.workflow_mode_order)).assertDoesNotExist()
            compose.onNodeWithTag("workflow-mode").performClick()
            compose.onNodeWithText(context.getString(R.string.ai_find_covers)).performClick()
            compose.onNodeWithText(context.getString(R.string.workflow_mode_order)).assertDoesNotExist()
            compose.waitUntil(8000) { runBlocking { graph.settings.workflowPreferences.first().mode == "COVER" } }
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithTag("discover-BATCH").performClick()
            compose.onNodeWithContentDescription(context.getString(R.string.workflow_recipe_edit)).performClick()
            compose.onNodeWithTag("reorder-METADATA").assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.save)).performClick()
            compose.waitUntil(8000) { runBlocking { graph.settings.workflowPreferences.first().recipes.isNotEmpty() } }
        } finally {
            runBlocking {
                graph.settings.setModules(original.discoverOrder, original.hiddenModules)
                graph.settings.editWorkflow { prefs }
                graph.aiTools.profiles.setEnabled(enabled)
            }
        }
    }

    @Test fun miniPlayerFillsToThePausedPositionAndFullPlayerSeeksByAccessibility() {
        val uri = fixture("qa.mp3", "audio/mpeg")
        val id = trackId(uri)
        val player = connect()
        waitForTag("track:$id")
        compose.onNodeWithTag("track:$id").performClick()
        waitPlaying(player, id)
        val duration = compose.runOnIdle { player.pause(); player.seekTo(0L); player.duration }
        assertTrue(duration > 0)
        val mini = compose.onNodeWithTag("mini-player")
        val empty = mini.captureToImage().toPixelMap()
        compose.runOnIdle { player.seekTo(duration * 3 / 4) }
        fun colorAt(image: androidx.compose.ui.graphics.PixelMap) = image[image.width / 3, image.height / 7]
        compose.waitUntil(8_000) { colorAt(mini.captureToImage().toPixelMap()) != colorAt(empty) }
        compose.onNodeWithTag("open-full-player").performClick()
        waitForTag("seek")
        compose.onNodeWithTag("seek").performSemanticsAction(SemanticsActions.SetProgress) { it(duration / 2f) }
        compose.waitUntil(8_000) { compose.runOnIdle { abs(player.currentPosition - duration / 2) < 120L } }
    }

    @Test fun seekThumbHasNoSecondShadowInAllThreeStylesAndBothThemes() {
        val uri = fixture("qa.mp3", "audio/mpeg")
        val id = trackId(uri)
        val player = connect()
        waitForTag("track:$id")
        compose.onNodeWithTag("track:$id").performClick()
        waitPlaying(player, id)
        val duration = compose.runOnIdle { player.pause(); player.duration }
        compose.onNodeWithTag("open-full-player").performClick()
        waitForTag("seek")
        val previous = runBlocking { graph.settings.settings.first() }
        val seek = compose.onNodeWithTag("seek")
        fun seekTo(fraction: Float) {
            val target = (duration * fraction).toLong()
            seek.performSemanticsAction(SemanticsActions.SetProgress) { it(target.toFloat()) }
            compose.waitUntil(8000) { compose.runOnIdle { abs(player.currentPosition - target) < 120L } }
            compose.waitForIdle()
        }
        try {
            for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                runBlocking { graph.settings.setTheme(theme) }
                for (style in 0..2) {
                    runBlocking { graph.settings.editVisual { it.copy(seekStyle = style) } }
                    seekTo(0f)
                    val start = seek.captureToImage().toPixelMap()
                    seekTo(.5f)
                    val middle = seek.captureToImage().toPixelMap()
                    val x = middle.width / 2
                    val y = middle.height / 2
                    assertTrue("Visible thumb $theme/$style", abs(start[x, y].luminance() - middle[x, y].luminance()) > .08f)
                    for (row in listOf(y - middle.height / 5, y + middle.height / 5)) {
                        assertTrue("Unexpected paint outside thumb $theme/$style",
                            abs(middle[x, row].luminance() - start[x, row].luminance()) < .05f)
                    }
                    seekTo(1f)
                }
            }
        } finally {
            runBlocking { graph.settings.setTheme(previous.theme); graph.settings.editVisual { it.copy(seekStyle = previous.visual.seekStyle) } }
        }
    }

    @Test fun navigationPillStartsBeforeThePageFinishesSwitching() {
        waitForTag("navigation-pill")
        val pill = compose.onNodeWithTag("navigation-pill", useUnmergedTree = true)
        val start = pill.fetchSemanticsNode().boundsInRoot.left
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("tab-Library").performClick()
            compose.mainClock.advanceTimeBy(32)
            assertTrue("Pill should move within two animation frames", pill.fetchSemanticsNode().boundsInRoot.left > start)
            compose.mainClock.advanceTimeBy(240)
            compose.onNodeWithTag("tab-Library").assertIsSelected()
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun draggingFromAnUnselectedTabCommitsTheFingerDestinationOnlyOnRelease() {
        waitForTag("bottom-tab-strip")
        val strip = compose.onNodeWithTag("bottom-tab-strip")
        strip.performTouchInput {
            val segment = width / 4f
            down(Offset(segment * 1.8f, height / 2f))
            moveTo(Offset(segment * 2.25f, height / 2f))
        }
        compose.onNodeWithTag("tab-Songs").assertIsSelected()
        strip.performTouchInput { up() }
        compose.onNodeWithTag("tab-Search").assertIsSelected()
        strip.performTouchInput {
            val segment = width / 4f
            down(Offset(segment * 3.5f, height / 2f))
            moveTo(Offset(segment * .5f, height / 2f))
            cancel()
        }
        compose.onNodeWithTag("tab-Search").assertIsSelected()
    }

    private fun dragFromSongsToSearch() {
        val strip = compose.onNodeWithTag("bottom-tab-strip")
        strip.performTouchInput {
            val tabWidth = width / 4f
            val y = height / 2f
            down(Offset(tabWidth / 2f, y))
            advanceEventTime(600)
            moveTo(Offset(tabWidth * 3.5f, y))
            cancel()
        }
        compose.onNodeWithTag("tab-Songs").assertIsSelected()

        strip.performTouchInput {
            val tabWidth = width / 4f
            val y = height / 2f
            down(Offset(tabWidth / 2f, y))
            advanceEventTime(600)
            moveTo(Offset(tabWidth * 2.35f, y))
        }
        compose.onNodeWithTag("tab-Songs").assertIsSelected()
        strip.performTouchInput { up() }
        compose.onNodeWithTag("tab-Search").assertIsSelected()
        compose.onNodeWithTag("discover-BILIBILI").assertIsDisplayed()
    }

    @Test fun playsFourFormatsAndRemovesDeletedTracksWithoutWholeLibraryPermission() {
        val player = connect()
        assertEquals(PackageManager.PERMISSION_DENIED,
            ContextCompat.checkSelfPermission(context, graph.library.audioPermission))
        val fixtures = listOf(
            fixture("qa.mp3", "audio/mpeg"),
            fixture("qa.flac", "audio/flac"),
            fixture("qa.m4a", "audio/mp4"),
            fixture("qa.wav", "audio/wav"),
        )
        runBlocking { graph.library.refreshNow() }
        for ((index, uri) in fixtures.withIndex()) {
            val tag = trackId(uri)
            compose.onNodeWithTag("song-list").performScrollToKey("track:$tag")
            compose.onNodeWithTag("track:$tag").performClick()
            waitPlaying(player, tag)
            if (index == 3) {
                compose.onNodeWithTag("open-full-player").performClick()
                waitForTag("full-player")
                compose.onNodeWithTag("seek").assertIsDisplayed()
                compose.onNodeWithTag("show-queue").performClick()
                waitForTag("queue-list")
                val expected = runBlocking { graph.library.queueTracks(app.semplice.player.library.TrackSelection()).map { it.id }.toSet() }
                val actual = compose.runOnIdle { List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } }
                assertEquals(expected, actual.toSet())
                assertEquals(expected.size, actual.size)
                assertTrue(actual.containsAll(fixtures.map(::trackId)))
            }
        }
        compose.runOnIdle { player.pause() }
        val removed = fixtures.first()
        runBlocking(Dispatchers.IO) {
            context.contentResolver.delete(removed, null, null)
            graph.library.refreshNow()
            assertTrue(graph.library.availableByIds(listOf(trackId(removed))).isEmpty())
        }
        media.remove(removed)
    }

    @Test fun scrollsTenThousandRowsAndPreservesScrollAndPlaybackAcrossTabs() {
        val player = connect()
        val uri = fixture("qa.wav", "audio/wav")
        runBlocking(Dispatchers.IO) {
            graph.library.refreshNow()
            synthetic = true
            (0 until 10_000).chunked(256).forEach { group ->
                graph.db.library().upsertTracks(group.map { n ->
                    Track(id = "qa-synthetic-$n", uri = uri.toString(), title = benchmarkName(n),
                        artist = "Semplice QA", album = "Benchmark", albumKey = "qa", ownedByApp = true,
                        folderKey = "qa", folder = "QA", durationMs = 24_000)
                })
            }
            graph.db.library().upsertTracks(listOf(Track(id = "qa-synthetic-z", uri = uri.toString(),
                title = "Zzz QA index endpoint", artist = "Test", ownedByApp = true)))
        }
        waitForTag("track:qa-synthetic-0")
        val index = runBlocking {
            graph.library.queueTracks(app.semplice.player.library.TrackSelection()).indexOfFirst { it.id == "qa-synthetic-99" }
        }
        check(index >= 0)
        val home = runBlocking { graph.settings.settings.first() }
        compose.onNodeWithTag("song-list").performScrollToIndex(index + if (home.showHistoryShortcut || home.showDownloadsShortcut) 1 else 0)
        waitForTag("track:qa-synthetic-99")
        val start = SystemClock.elapsedRealtime()
        compose.onNodeWithTag("track:qa-synthetic-99").performClick()
        waitPlaying(player, "qa-synthetic-99")
        compose.onNodeWithTag("tab-Search").performClick()
        waitPlaying(player, "qa-synthetic-99")
        compose.onNodeWithTag("tab-Songs").performClick()
        waitForTag("track:qa-synthetic-99")
        waitPlaying(player, "qa-synthetic-99")
        Log.i("SempliceQA", "10,000-row smoke: index 100 rendered and restored after tab switch in " +
            (SystemClock.elapsedRealtime() - start) + " ms")
        val z = "track:qa-synthetic-z"
        val position = runBlocking { graph.library.alphabet(TrackOrder.TITLE).first()["Z"] }
        check(position != null && position > 9_000)
        // Tap the rendered Z rather than guessing its touch coordinate from the
        // outer rail, whose height changes when the mini-player appears.
        compose.onNodeWithTag("alphabet-letter-Z").performTouchInput { click(center) }
        try {
            compose.waitUntil(12_000) { compose.onAllNodesWithTag(z).fetchSemanticsNodes().isNotEmpty() }
        } catch (error: Throwable) {
            throw AssertionError("Z target rank=$position, available=" +
                runBlocking { graph.library.track("qa-synthetic-z")?.available } +
                ", visible=" + compose.onAllNodesWithText("Benchmark", substring = true).fetchSemanticsNodes().take(8)
                    .map { it.config.toString().take(130) }, error)
        }
    }

    @Test fun libraryChipsOnlyReorderInEditorAndPreserveCurrentCategory() {
        runBlocking { graph.settings.setLibraryOrder(LibraryCategory.entries, default = LibraryCategory.PLAYLISTS) }
        try {
            compose.onNodeWithTag("tab-Library").performClick()
            val strip = compose.onNodeWithTag("library-category-strip")
            strip.performScrollToIndex(0)
            val bounds = strip.fetchSemanticsNode().boundsInRoot
            val album = compose.onNodeWithTag("library-ALBUMS").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
            val artist = compose.onNodeWithTag("library-ARTISTS").fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
            strip.performTouchInput {
                down(album)
                advanceEventTime(650)
                moveTo(artist)
                up()
            }
            assertEquals(LibraryCategory.ALBUMS, runBlocking { graph.settings.settings.first().libraryOrder.first() })
            compose.onNodeWithTag("library-edit-tabs").performClick()
            compose.onNodeWithTag("category-up-ARTISTS").assertDoesNotExist()
            compose.onNodeWithTag("category-down-ARTISTS").assertDoesNotExist()
            val actions = compose.onNodeWithTag("category-drag-ARTISTS").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
            val moveUp = actions.single { it.label == context.getString(R.string.move_up) }
            compose.runOnIdle { assertTrue(moveUp.action()) }
            assertEquals(LibraryCategory.ALBUMS, runBlocking { graph.settings.settings.first().libraryOrder.first() })
            compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
            assertEquals(LibraryCategory.ALBUMS, runBlocking { graph.settings.settings.first().libraryOrder.first() })
            compose.onNodeWithTag("library-edit-tabs").performClick()
            compose.onNodeWithTag("category-drag-ARTISTS").performTouchInput {
                down(center)
                moveTo(Offset(center.x, -height.toFloat()))
                up()
            }
            compose.onNodeWithTag("save-library-order").performClick()
            compose.waitUntil(10_000) { runBlocking { graph.settings.settings.first().libraryOrder.first() } == LibraryCategory.ARTISTS }
            compose.onNodeWithTag("library-PLAYLISTS").assertIsSelected()
            compose.onNodeWithTag("library-edit-tabs").performClick()
            compose.onNodeWithTag("category-default-ARTISTS").performClick()
            compose.onNodeWithTag("category-show-ALBUMS").performClick()
            compose.onNodeWithTag("save-library-order").performClick()
            compose.waitUntil(10_000) { LibraryCategory.ALBUMS in runBlocking { graph.settings.settings.first().hiddenLibraryCategories } }
            compose.onNodeWithTag("library-ALBUMS").assertDoesNotExist()
            compose.onNodeWithTag("library-ARTISTS").assertIsSelected()
        } finally {
            runBlocking { graph.settings.setLibraryOrder(LibraryCategory.entries, default = LibraryCategory.PLAYLISTS) }
        }
    }

    @Test fun themeCardsKeepDayAndNightIndependentAndLicensesUseAScrollPage() {
        val prefs = graph.settings
        runBlocking {
            prefs.setTheme(ThemeMode.LIGHT)
            prefs.setFollowSystem(true, false)
        }
        try {
            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-THEME").performClick()
            waitForTag("setting-theme-day")
            compose.onNodeWithTag("setting-theme-day").performClick()
            compose.onNodeWithTag("theme-slot-DARK").performClick()
            compose.waitUntil(10_000) {
                runBlocking { prefs.settings.first().let { it.dayTheme == ThemePack.DARK && it.nightTheme == ThemePack.DARK } }
            }
            val before = rootColorLuminance()
            compose.onNodeWithTag("setting-theme-follow").performClick()
            compose.waitUntil(10_000) { runBlocking { prefs.settings.first().theme } == ThemeMode.DARK }
            assertTrue(kotlin.math.abs(before - rootColorLuminance()) < .01f)
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithTag("settings-open-ABOUT").performClick()
            compose.onNodeWithTag("setting-licenses").performClick()
            waitForTag("licenses-list")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Miuix", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("licenses-list").performScrollToIndex(12)
            compose.onNodeWithTag("licenses-list").performScrollToIndex(0)
            compose.onNodeWithText("Miuix", substring = true).assertIsDisplayed()
        } finally {
            runBlocking {
                prefs.bindTheme(SystemThemeSlot.DAY, ThemePack.LIGHT)
                prefs.bindTheme(SystemThemeSlot.NIGHT, ThemePack.DARK)
                prefs.setTheme(ThemeMode.SYSTEM)
            }
        }
    }

    @Test fun miniQueueBatchMoveKeepsThePlayingDuplicateAndSavesFavorites() {
        val player = connect()
        val first = trackId(fixture("qa.wav", "audio/wav"))
        val second = trackId(fixture("qa.mp3", "audio/mpeg"))
        val rows = runBlocking { graph.library.availableByIds(listOf(first, second)) }
        try {
            compose.runOnIdle {
                val a = rows.getValue(first).asMediaItem()
                player.setMediaItems(listOf(a, a, rows.getValue(second).asMediaItem()), 1, 0)
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.prepare()
                player.play()
            }
            waitPlaying(player, first)
            val keys = compose.runOnIdle { List(3) { player.getMediaItemAt(it).mediaMetadata.extras!!.getString("semplice.queueEntry")!! } }
            assertEquals(3, keys.toSet().size)
            compose.onNodeWithTag("mini-queue").performClick()
            compose.onNodeWithTag("queue-edit").performClick()
            for (id in listOf(keys.first(), keys.last())) compose.onNodeWithTag("queue-select:$id").performClick()
            compose.onNodeWithTag("drag-order:${keys.first()}", useUnmergedTree = true).performTouchInput {
                down(center)
                moveTo(Offset(center.x, center.y + height * 1.65f))
                up()
            }
            compose.waitUntil(10_000) { compose.runOnIdle {
                player.getMediaItemAt(0).mediaMetadata.extras?.getString("semplice.queueEntry") == keys[1]
            } }
            assertTrue(compose.runOnIdle { player.isPlaying && player.currentMediaItemIndex == 0 })
            compose.onNodeWithTag("queue-favorite-batch").performClick()
            compose.waitUntil(10_000) { runBlocking { graph.library.favorites.first().containsAll(listOf(first, second)) } }
            compose.onNodeWithTag("queue-remove-batch").performClick()
            compose.waitUntil(10_000) { compose.runOnIdle { player.mediaItemCount == 1 && player.isPlaying } }
            assertEquals(keys[1], compose.runOnIdle { player.currentMediaItem!!.mediaMetadata.extras!!.getString("semplice.queueEntry") })
        } finally {
            runBlocking {
                for (id in listOf(first, second)) if (graph.db.library().isFavorite(id)) graph.library.toggleFavorite(id)
            }
        }
    }

    @Test fun equalizerFromPlayingTrackAdjustsTheSelectedBand() {
        val player = connect()
        val id = trackId(fixture("qa.wav", "audio/wav"))
        val original = runBlocking { graph.effects.snapshot() }
        val originalRepeat = compose.runOnIdle { player.repeatMode }
        try {
            runBlocking { graph.library.refreshNow() }
            compose.runOnIdle { graph.effects.reset(); player.repeatMode = Player.REPEAT_MODE_ONE }
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-controls")
            if (compose.onAllNodesWithTag("player-audio-effects").fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithTag("player-more").performClick()
            }
            compose.onNodeWithTag("player-audio-effects").performClick()
            val state = graph.effects.state.value
            if (state.canEdit && state.bands.isNotEmpty()) {
                compose.onNodeWithContentDescription(context.getString(R.string.effects_equalizer)).performClick()
                val index = state.bands.lastIndex
                compose.onNodeWithTag("eq-band-$index").performScrollTo().performClick().assertIsSelected()
                compose.onNodeWithTag("eq-band-gain").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) {
                    it(state.maximum.toFloat())
                }
                compose.waitUntil(5_000) { graph.effects.state.value.bands[index].level > 0 }
            } else {
                val reason = if (state.bands.isNotEmpty()) R.string.effects_control_unavailable
                    else if (state.session > 0) R.string.effects_not_supported else R.string.effects_play_first
                compose.onNodeWithText(context.getString(reason)).assertIsDisplayed()
            }
            compose.onNodeWithText(context.getString(R.string.done)).performClick()
            waitPlaying(player, id)
        } finally {
            compose.runOnIdle { player.repeatMode = originalRepeat }
            runBlocking { graph.effects.restoreSettings(original) }
        }
    }

    @Test fun metadataEntryUpdatesThePlayingTitleWithoutRestartingAudio() {
        val player = connect()
        val uri = fixture("qa.wav", "audio/wav")
        val id = trackId(uri)
        runBlocking { graph.library.refreshNow() }
        waitForTag("track:$id")
        compose.runOnIdle { player.repeatMode = Player.REPEAT_MODE_ALL }
        compose.onNodeWithTag("track:$id").performClick()
        waitPlaying(player, id)
        compose.onNodeWithTag("open-full-player").performClick()
        waitForTag("player-controls")
        compose.onNodeWithTag("player-more").performClick()
        compose.onNodeWithTag("show-metadata").performClick()
        waitForTag("metadata-track-title")
        compose.onNodeWithTag("metadata-track-title").performTextReplacement("QA metadata new title")
        compose.onNodeWithTag("metadata-details").performScrollToNode(hasTestTag("metadata-save-local"))
        compose.onNodeWithTag("metadata-save-local").performClick()
        compose.waitUntil(10_000) { runBlocking { graph.library.track(id)?.title } == "QA metadata new title" }
        waitPlaying(player, id)
        compose.waitUntil(10_000) { compose.runOnIdle { player.currentMediaItem?.mediaMetadata?.title?.toString() } == "QA metadata new title" }
        runBlocking { graph.db.library().removeOverride(id) }
    }

    @Test fun manualLyricsSaveBothTimedAndUntimedLinesWithoutEnablingAi() {
        val player = connect()
        val uri = fixture("qa.wav", "audio/wav")
        val id = trackId(uri)
        val originalAi = graph.aiTools.profiles.enabled.value
        try {
            runBlocking { graph.aiTools.profiles.setEnabled(false); graph.library.refreshNow() }
            waitForTag("track:$id")
            compose.onNodeWithText("Semplice").assertIsDisplayed()
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            compose.runOnIdle { player.pause(); player.seekTo(450L) }
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-controls")
            compose.onNodeWithTag("player-more").performClick()
            compose.onNodeWithTag("player-ai-transcribe").assertDoesNotExist()
            compose.onNodeWithTag("player-edit-lyrics-menu").performClick()
            waitForTag("lyrics-editor")
            compose.onNodeWithTag("lyric-text-0").performTextReplacement("Timed QA words")
            compose.onNodeWithTag("lyric-stamp-0").performClick()
            compose.onNodeWithTag("lyric-add").performClick()
            waitForTag("lyric-text-1")
            compose.onNodeWithTag("lyric-text-1").performTextReplacement("Untimed QA words")
            compose.onNodeWithTag("lyric-save").performClick()
            compose.waitUntil(10_000) { runBlocking { graph.lyrics.load(id, null).lines.size } == 2 }
            val stored = runBlocking { graph.lyrics.load(id, null) }
            assertEquals(listOf("Timed QA words", "Untimed QA words"), stored.lines.map { it.text })
            assertTrue(stored.lines.first().timeMs != null)
            assertEquals(null, stored.lines.last().timeMs)
        } finally {
            runBlocking { graph.lyrics.clear(id); graph.aiTools.profiles.setEnabled(originalAi) }
        }
    }

    @Test fun puttingAnOnlineItemInTheSessionKeepsTheLocalResumeSnapshot() {
        val player = connect()
        val uri = fixture("qa.wav", "audio/wav")
        val id = trackId(uri)
        try {
            val local = runBlocking {
                graph.settings.setBilibiliEnabled(true)
                graph.library.refreshNow()
                requireNotNull(graph.library.track(id))
            }
            compose.runOnIdle {
                player.stop()
                player.setMediaItems(listOf(local.asMediaItem()), 0, 450)
            }
            compose.waitUntil(10_000) { runBlocking { graph.resume.load()?.ids } == listOf(id) }
            val old = runBlocking { graph.resume.load() }
            val bv = "BV1r7411p7R4"
            val part = PluginTrack(requireNotNull(biliTrackId(bv, "123")), "QA online", "", "", 0, 1, bilibiliPage(bv))
            // Do not call prepare. This exercises the same session boundary without a network request.
            compose.runOnIdle { player.setMediaItems(listOf(part.asMediaItem()), 0, 0) }
            compose.waitUntil(10_000) { compose.runOnIdle { player.currentMediaItem?.mediaId?.startsWith("plugin:") } == true }
            assertEquals(old, runBlocking { graph.resume.load() })
            runBlocking { graph.settings.setBilibiliEnabled(false) }
            compose.waitUntil(10_000) { compose.runOnIdle { player.mediaItemCount } == 0 }
            assertEquals(old, runBlocking { graph.resume.load() })
        } finally {
            runBlocking { graph.settings.setBilibiliEnabled(false) }
        }
    }

    @Test fun searchUsesOnlyThePluginEntryAndBackReturnsToSearch() {
        runBlocking { graph.settings.setBilibiliEnabled(false) }
        compose.onNodeWithTag("tab-Search").performClick()
        compose.onNodeWithTag("discover-BILIBILI").performClick()
        compose.onNodeWithTag("search-field").assertDoesNotExist()
        compose.onNodeWithTag("search-manage-plugins").performClick()
        compose.onNodeWithTag("tab-Settings").assertIsSelected()
        waitForTag("setting-bilibili")
        compose.onNodeWithTag("demo-source").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithTag("tab-Search").assertIsSelected()
        waitForTag("search-placeholder")
        assertEquals(setOf("bilibili", "youtube"), graph.pluginSearch.providerIds)
        assertTrue(!runBlocking { graph.settings.settings.first().bilibiliEnabled })
    }

    @Test fun officialAndroidShareNavigatesToTheExactVideoAndKeepsThePluginChoice() {
        val old = runBlocking { graph.settings.settings.first().bilibiliEnabled }
        val id = "BV1r7411p7R4"
        try {
            runBlocking { graph.settings.setBilibiliEnabled(false) }
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "【共享视频】 https://m.bilibili.com/video/$id?p=2&share_source=copy")
            val aliases = context.packageManager.queryIntentActivities(send.setPackage(context.packageName), 0)
            assertTrue(aliases.any { it.activityInfo.name.endsWith(".ShareBilibili") })
            val launchIntent = Intent(compose.activity.intent)
            instrumentation.runOnMainSync { instrumentation.callActivityOnNewIntent(compose.activity, send) }
            waitForTag("search-placeholder")
            compose.runOnIdle { assertTrue(launchIntent.filterEquals(compose.activity.intent)) }
            compose.activityRule.scenario.recreate()
            waitForTag("search-placeholder")
            compose.runOnIdle {
                val model = androidx.lifecycle.ViewModelProvider(compose.activity)[MainViewModel::class.java]
                assertEquals("https://www.bilibili.com/video/$id?p=2", model.pendingBiliInput.value)
                model.pendingBiliInput.value = null
            }
        } finally { runBlocking { graph.settings.setBilibiliEnabled(old) } }
    }

    @Test fun searchCanClearTheInputWithoutClearingSavedHistoryAndDeleteSelectedRows() {
        val oldEnabled = runBlocking { graph.settings.settings.first().bilibiliEnabled }
        val dao = graph.db.organizing()
        val first = "qa-search-first"
        val other = "qa-search-other"
        try {
            runBlocking {
                graph.settings.setBilibiliEnabled(true)
                dao.saveSearch(app.semplice.player.data.SearchRecord("bilibili", first, "QA search one", 100L))
                dao.saveSearch(app.semplice.player.data.SearchRecord("bilibili", other, "QA search two", 200L))
                dao.saveSearch(app.semplice.player.data.SearchRecord("netease", other, "QA NetEase", 300L))
            }
            compose.onNodeWithTag("tab-Search").performClick()
            compose.onNodeWithTag("discover-BILIBILI").performClick()
            waitForTag("bili-search-input")
            compose.onNodeWithTag("bili-search-input").performTextReplacement("A draft")
            compose.onNodeWithTag("bili-search-clear").performClick()
            assertTrue(runBlocking { dao.searchHistory("bilibili").first().any { it.key == first } })
            compose.onNodeWithTag("search-history").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("QA search one").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-history-edit").fetchSemanticsNodes().singleOrNull()?.let { node ->
                    androidx.compose.ui.semantics.SemanticsProperties.Disabled !in node.config
                } == true
            }
            compose.onNodeWithTag("search-history-edit").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            waitForTag("search-history-delete")
            compose.onNodeWithTag("search-history-list").performScrollToNode(hasTestTag("search-history-select:$first"))
            compose.onNodeWithTag("search-history-select:$first").performClick()
            compose.onNodeWithTag("search-history-delete").performClick()
            compose.waitUntil(10_000) { runBlocking { dao.searchHistory("bilibili").first().none { it.key == first } } }
            assertTrue(runBlocking { dao.searchHistory("bilibili").first().any { it.key == other } })
            compose.onNodeWithTag("search-history-clear-all").performClick()
            compose.onNodeWithText(context.getString(R.string.remove)).performClick()
            compose.waitUntil(10_000) { runBlocking { dao.searchHistoryCount().first() } == 0 }
            compose.onNodeWithText(context.getString(R.string.done)).performClick()
            compose.onNodeWithTag("search-source-netease").assertDoesNotExist()
            compose.onNodeWithTag("search-downloads").performClick()
            compose.onNodeWithTag("plugin-downloads").assertIsDisplayed()
        } finally {
            runBlocking {
                dao.deleteSearches("bilibili", listOf(first, other))
                dao.deleteSearches("netease", listOf(other))
                graph.settings.setBilibiliEnabled(oldEnabled)
            }
        }
    }

    @Test fun settingsOwnAudioPermissionAndLanguageAndThemeSurviveRecreation() {
        try {
            compose.onNodeWithTag("setting-audio-permission").assertDoesNotExist()
            compose.onNodeWithTag("tab-Library").performClick()
            compose.onNodeWithTag("setting-audio-permission").assertDoesNotExist()
            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-PERMISSIONS").performClick()
            compose.onNodeWithTag("setting-audio-permission").assertIsDisplayed()
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithTag("settings-open-BASIC").performClick()
            compose.onNodeWithTag("setting-language").performClick()
            compose.onNodeWithTag("language-CHINESE").performClick()
            waitForTag("settings-BASIC")
            compose.onNodeWithTag("tab-Settings").assertTextContains("设置")
            compose.onNodeWithTag("tab-Library").assertTextContains("音乐库")

            compose.onNodeWithTag("setting-language").performClick()
            compose.onNodeWithTag("language-ENGLISH").performClick()
            waitForTag("settings-BASIC")
            compose.onNodeWithTag("tab-Settings").assertTextContains("Settings")
            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-THEME").performClick()
            chooseTheme("LIGHT")
            assertTrue(rootColorLuminance() > .85f)
            chooseTheme("DARK")
            assertTrue(rootColorLuminance() < .08f)
            compose.activityRule.scenario.recreate()
            waitForTag("settings-THEME")
            assertTrue(rootColorLuminance() < .08f)
            compose.onNodeWithTag("theme-DARK").assertIsSelected()
        } finally {
            runBlocking { graph.settings.setTheme(ThemeMode.SYSTEM) }
            compose.runOnUiThread { AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList()) }
        }
    }

    @Test fun playlistSupportsPickingSongsFromLibraryAndBatchAddingFromSongsTab() {
        val uri = fixture("qa.wav", "audio/wav")
        val track = trackId(uri)
        val name = "QA playlist"
        val playlist = runBlocking {
            graph.library.refreshNow()
            graph.library.createPlaylist(name)
        }
        createdPlaylists.add(playlist)

        waitForTag("track-menu:$track")
        compose.onNodeWithTag("track-menu:$track").performClick()
        compose.onNodeWithText(context.getString(R.string.add_to_playlist)).performScrollTo().performClick()
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { runBlocking { graph.db.library().playlistTracksForQueue(playlist).singleOrNull()?.id == track } }
        runBlocking { graph.library.removeFromPlaylist(playlist, track) }
        compose.onNodeWithTag("track-menu:$track").performClick()
        compose.onNodeWithText(context.getString(R.string.add_to_queue)).performClick()
        compose.onNodeWithTag("tab-Library").performClick()
        compose.onNodeWithTag("library-category-strip").performScrollToNode(hasTestTag("library-PLAYLISTS"))
        compose.onNodeWithTag("library-PLAYLISTS").performClick()
        compose.onNodeWithTag("star-playlist-$playlist").performClick()
        compose.waitUntil(10_000) { runBlocking { graph.library.playlists.first().any { it.id == playlist && it.starred } } }
        compose.onNodeWithTag("playlist-starred-tab").performClick()
        compose.onNodeWithTag("playlist-starred-tab").assertIsSelected()
        compose.onNodeWithText(name).assertIsDisplayed()
        compose.onNodeWithTag("playlist-local-tab").performClick()
        compose.onNodeWithText(name).performClick()
        compose.onNodeWithTag("playlist-add-songs").performClick()
        waitForTag("playlist-pick:$track")
        compose.onNodeWithTag("playlist-pick:$track").performClick()
        compose.onNodeWithTag("playlist-picker-done").performClick()
        waitForTag("track:$track")
        assertEquals(listOf(track), runBlocking { graph.db.library().playlistTracksForQueue(playlist).map { it.id } })
        compose.onNodeWithTag("tab-Songs").performClick()
        compose.onNodeWithTag("songs-multiselect").performClick()
        waitForTag("select-track:$track")
        compose.onNodeWithTag("select-track:$track").performClick()
        compose.onNodeWithTag("batch-add-to-playlist").performClick()
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("batch-add-to-playlist").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(track), runBlocking { graph.db.library().playlistTracksForQueue(playlist).map { it.id } })
    }

    @Test fun historyAndDownloadShortcutsOpenAndCanBeHiddenIndependently() {
        val previousLayout = runBlocking {
            val previous = graph.settings.settings.first().visual.inlineShortcuts
            graph.settings.editVisual { it.copy(inlineShortcuts = VisualStyle().inlineShortcuts) }
            graph.settings.setHistoryShortcut(true)
            graph.settings.setDownloadsShortcut(true)
            previous
        }
        val player = connect()
        val uri = fixture("qa.wav", "audio/wav")
        val id = trackId(uri)
        try {
            runBlocking { graph.library.refreshNow() }
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            compose.waitUntil(10_000) { runBlocking { graph.history.recent.first().any { it.mediaId == id } } }

            compose.onNodeWithTag("open-full-player").performClick()
            compose.onNodeWithTag("player-tab-lyrics").performClick()
            waitForTag("player-lyrics-empty")
            compose.onNodeWithTag("player-tab-cover").performClick()
            waitForTag("player-cover")
            compose.onNodeWithTag("close-full-player").performClick()

            compose.onNodeWithTag("song-list").performScrollToIndex(0)
            val history = compose.onNodeWithTag("songs-history")
            val downloads = compose.onNodeWithTag("songs-downloads")
            val first = history.fetchSemanticsNode().boundsInRoot
            val second = downloads.fetchSemanticsNode().boundsInRoot
            assertTrue(first.top == second.top && first.right <= second.left + 1f)
            runBlocking { graph.settings.editVisual { it.copy(inlineShortcuts = false) } }
            compose.waitUntil(5_000) {
                val a = history.fetchSemanticsNode().boundsInRoot
                val b = downloads.fetchSemanticsNode().boundsInRoot
                a.left == b.left && a.bottom <= b.top + 1f
            }
            compose.onNodeWithTag("songs-history").performClick()
            waitForTag("playback-history")
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithTag("songs-downloads").performClick()
            waitForTag("plugin-downloads")
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            runBlocking { graph.settings.setHistoryShortcut(false) }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("songs-history").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("songs-downloads").assertIsDisplayed()
            runBlocking { graph.settings.setDownloadsShortcut(false) }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("songs-downloads").fetchSemanticsNodes().isEmpty() }
        } finally {
            runBlocking {
                graph.settings.setHistoryShortcut(true)
                graph.settings.setDownloadsShortcut(true)
                graph.settings.editVisual { it.copy(inlineShortcuts = previousLayout) }
                graph.db.history().remove(id)
            }
        }
    }

    @Test fun coverShapeSpectrumAndTimerRemainIndependent() {
        val player = connect()
        val saved = runBlocking { graph.settings.settings.first().visual }
        fun visual() = runBlocking { graph.settings.settings.first().visual }
        val id = trackId(fixture("qa.wav", "audio/wav"))
        try {
            runBlocking {
                graph.settings.editVisual {
                    it.copy(coverPresentation = app.semplice.player.data.CoverPresentation.STATIC,
                        playerRoundCover = false, roundCover = false, staticSpectrum = false, vinylSpectrum = false)
                }
            }
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            compose.runOnIdle { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-cover")
            compose.onNodeWithTag("player-cover").performClick()
            waitForTag("large-cover-round-true")
            compose.onNodeWithTag("cover-mode-SPECTRUM").assertDoesNotExist()
            compose.onNodeWithTag("large-cover-round-true").performClick()
            compose.waitUntil(5000) { visual().playerCoverIsRound }
            assertTrue(!visual().roundCover)
            compose.onNodeWithTag("cover-spectrum").performClick()
            waitForTag("spectrum-options")
            compose.onNodeWithTag("cover-mode-VINYL").performClick()
            compose.waitUntil(5000) { visual().coverPresentation == app.semplice.player.data.CoverPresentation.VINYL }
            assertTrue(visual().staticSpectrum && !visual().vinylSpectrum)
            compose.onNodeWithTag("cover-done").performClick()
            // The whole cover is one accessibility action. The tonearm is drawn inside it.
            compose.onNodeWithTag("vinyl-tonearm", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("player-timer").assertIsDisplayed().performClick()
            compose.onNodeWithText(context.getString(R.string.sleep_end)).assertIsDisplayed()
        } finally {
            runBlocking { graph.settings.editVisual { saved } }
        }
    }

    @Test fun missingCoverFollowsTheAppThemeAndYieldsToCustomArtwork() {
        val player = connect()
        val originalTheme = runBlocking { graph.settings.settings.first().theme }
        val id = trackId(fixture("qa.wav", "audio/wav"))
        val custom = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.MAGENTA) }
        val bytes = ByteArrayOutputStream().use { out -> custom.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
        try {
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            compose.runOnIdle { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-cover")
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                runBlocking { graph.settings.setTheme(mode) }
                checkLegacyMark(mode == ThemeMode.DARK)
            }
            runBlocking { graph.covers.setOverride(id, bytes) }
            checkPlayerCover(custom)
            runBlocking { graph.covers.clearOverride(id) }
            checkLegacyMark(true)
        } finally {
            runBlocking { graph.covers.clearOverride(id); graph.settings.setTheme(originalTheme) }
        }
    }

    private fun checkLegacyMark(dark: Boolean) {
        compose.waitUntil(10_000) {
            val pixels = compose.onNodeWithTag("player-cover").captureToImage().toPixelMap()
            val background = pixels[pixels.width / 6, pixels.height / 2].luminance()
            val center = (8..24).flatMap { x -> (8..24).map { y ->
                pixels[x * pixels.width / 32, y * pixels.height / 32].luminance()
            } }
            if (dark) background < .22f && center.any { it > .65f }
            else background > .55f && center.any { it < .22f }
        }
    }

    private fun checkPlayerCover(reference: Bitmap) {
        val expected = reference.asImageBitmap().toPixelMap()
        compose.waitUntil(10_000) {
            val actual = compose.onNodeWithTag("player-cover").captureToImage().toPixelMap()
            var difference = 0f
            for (y in 3..13) for (x in 3..13) {
                val a = actual[x * actual.width / 16, y * actual.height / 16]
                val b = expected[x * expected.width / 16, y * expected.height / 16]
                difference += abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
            }
            difference / (121 * 3) < .07f
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun systemMediaControlsCanLoadTheOldCoverAndEmbeddedArt() {
        val loader = sessionCoverLoader(context)
        val art = checkNotNull(loader.loadBitmapFromMetadata(androidx.media3.common.MediaMetadata.EMPTY)).get(5, TimeUnit.SECONDS)
        val dark = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        assertEquals(256, art.width)
        assertEquals(art.width, art.height)
        val panel = art.getPixel(16, 128)
        assertTrue((64 until 192).any { x -> (64 until 192).any { y -> art.getPixel(x, y) != panel } })
        assertTrue(if (dark) android.graphics.Color.red(panel) < 80 else android.graphics.Color.red(panel) > 180)
        val cover = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.MAGENTA) }
        val bytes = ByteArrayOutputStream().use { out -> cover.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
        val metadata = androidx.media3.common.MediaMetadata.Builder().setArtworkData(bytes, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        val embedded = checkNotNull(loader.loadBitmapFromMetadata(metadata)).get(5, TimeUnit.SECONDS)
        assertTrue(cover.sameAs(embedded))
    }

    @Test fun appUpdatesAreAnExplicitActionUnderAbout() {
        compose.onNodeWithTag("tab-Settings").performClick()
        compose.onNodeWithTag("settings-open-ABOUT").performClick()
        compose.onNodeWithTag("settings-open-UPDATE").performClick()
        waitForTag("update-check")
        compose.onNodeWithTag("update-install").assertDoesNotExist()
        compose.onNodeWithTag("update-progress").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithTag("settings-ABOUT").assertIsDisplayed()
    }

    @Test fun launcherIconIsIndependentAndDoesNotInterruptPlayback() {
        val player = connect()
        try {
            runBlocking {
                graph.launcherIcons.choose(LauncherIconMode.LIGHT)
                graph.settings.setTheme(ThemeMode.LIGHT)
            }
            val audio = fixture("qa.wav", "audio/wav")
            runBlocking { graph.library.refreshNow() }
            val track = trackId(audio)
            waitForTag("track:$track")
            compose.runOnIdle { player.repeatMode = Player.REPEAT_MODE_ALL }
            compose.onNodeWithTag("track:$track").performClick()
            waitPlaying(player, track)
            assertLauncher(".MainActivity", R.mipmap.gram_light)

            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-THEME").performClick()
            chooseIcon("DARK", ".LauncherDark", R.mipmap.gram_dark)
            assertEquals(ThemeMode.LIGHT, runBlocking { graph.settings.settings.first().theme })
            waitPlaying(player, track)
            compose.activityRule.scenario.recreate()
            waitForTag("settings-THEME")
            compose.onNodeWithTag("settings-THEME").performScrollToNode(hasTestTag("setting-launcher-icon"))
            assertLauncher(".LauncherDark", R.mipmap.gram_dark)
            assertEquals(LauncherIconMode.DARK, runBlocking { graph.settings.settings.first().launcherIcon })

            chooseIcon("MIKU", ".LauncherMiku", R.mipmap.miku)
            chooseIcon("LIGHT", ".MainActivity", R.mipmap.gram_light)
            waitPlaying(player, track)
        } finally {
            compose.runOnIdle { player.repeatMode = Player.REPEAT_MODE_OFF }
            runBlocking {
                graph.launcherIcons.choose(LauncherIconMode.LIGHT)
                graph.settings.setTheme(ThemeMode.SYSTEM)
            }
        }
    }

    private fun chooseIcon(name: String, alias: String, icon: Int) {
        compose.onNodeWithTag("settings-THEME").performScrollToNode(hasTestTag("setting-launcher-icon"))
        compose.onNodeWithTag("setting-launcher-icon").performClick()
        compose.onNodeWithTag("launcher-icon-$name").performClick()
        compose.waitUntil(10_000) {
            launcherEntries().singleOrNull()?.activityInfo?.name == context.packageName + alias
        }
        assertLauncher(alias, icon)
    }

    @Suppress("DEPRECATION")
    private fun launcherEntries() = context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0,
    )

    private fun assertLauncher(alias: String, icon: Int) {
        val entry = launcherEntries().single()
        assertEquals(context.packageName + alias, entry.activityInfo.name)
        assertEquals(icon, entry.activityInfo.icon)
        assertEquals(R.mipmap.gram_light, entry.activityInfo.applicationInfo.icon)
    }

    private fun chooseTheme(value: String) {
        if (runBlocking { graph.settings.settings.first().theme } == ThemeMode.SYSTEM) {
            compose.onNodeWithTag("setting-theme-follow").performClick()
            compose.waitUntil(10_000) { runBlocking { graph.settings.settings.first().theme } != ThemeMode.SYSTEM }
        }
        compose.onNodeWithTag("theme-$value").performClick()
        compose.waitUntil(10_000) { runBlocking { graph.settings.settings.first().theme.name } == value }
    }

    private fun rootColorLuminance(): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return pixels[2, pixels.height / 2].luminance()
    }

    private fun connect(): MediaController {
        if (controller != null) return checkNotNull(controller)
        val future = compose.runOnIdle {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        playerFuture = future
        return future.get(60, TimeUnit.SECONDS).also { controller = it }
    }

    private fun waitPlaying(player: MediaController, id: String) {
        compose.waitUntil(35_000) {
            compose.runOnIdle { player.currentMediaItem?.mediaId == id && player.isPlaying && player.playerError == null }
        }
    }

    private fun waitForSelectedTab(tab: String) {
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("tab-$tab").fetchSemanticsNode().config
                .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false }
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(60_000) {
            runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }

    private fun fixture(asset: String, type: String): Uri = runBlocking {
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(Audio.DISPLAY_NAME, "Semplice QA " + asset)
                put(Audio.MIME_TYPE, type)
                put(Audio.RELATIVE_PATH, "Music/Semplice-QA/")
                put(Audio.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = checkNotNull(resolver.insert(Audio.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
            media.add(uri)
            checkNotNull(resolver.openOutputStream(uri, "w")).use { sink ->
                instrumentation.context.assets.open("audio/" + asset).use { it.copyTo(sink) }
            }
            resolver.update(uri, ContentValues().apply { put(Audio.IS_PENDING, 0) }, null, null)
            graph.library.indexPublished(uri)
            uri
        }
    }

    private fun trackId(uri: Uri) = "media:" + MediaStore.getVolumeName(uri) + ":" + uri.lastPathSegment
    private fun benchmarkName(index: Int) = String.format(Locale.ROOT, "Benchmark %05d", index)

}
