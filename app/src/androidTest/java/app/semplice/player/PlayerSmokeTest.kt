package app.semplice.player

import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.onRoot
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.library.Track
import app.semplice.player.library.TrackOrder
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemePack
import app.semplice.player.data.VisualStyle
import app.semplice.player.library.LibraryCategory
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.sessionCoverLoader
import app.semplice.player.script.BUNDLED_PLUGIN_IDS
import app.semplice.player.script.BUNDLED_RELEASES
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerSmokeTest : PlayerSmokeFixture() {
    private fun assertPageBehindControls() {
        val page = compose.onNodeWithTag("page-viewport").fetchSemanticsNode().boundsInRoot
        val controls = compose.onNodeWithTag("bottom-chrome").fetchSemanticsNode().boundsInRoot
        assertTrue("Content $page must extend behind floating controls $controls",
            page.top < controls.top && page.bottom >= controls.bottom - 1f)
    }

    @Test fun bundledPluginsAskForAccessBeforeRunning() {
        val store = graph.scripts.store
        runBlocking { store.awaitReady() }
        val initial = store.installed.value
        assertEquals(BUNDLED_PLUGIN_IDS, initial.map { it.manifest.id }.toSet())
        for (plugin in initial) {
            assertEquals(BUNDLED_RELEASES.getValue(plugin.manifest.id).version, plugin.manifest.version)
            assertTrue(plugin.signed && plugin.enabled && plugin.pendingReview && plugin.permissions.isEmpty())
            assertTrue(!store.allowed(plugin.manifest.id, plugin.digest))
        }
        compose.onNodeWithTag("tab-Search").performClick()
        waitForSelectedTab("Search")
        compose.onNodeWithTag("discover-import").assertIsDisplayed()
        val list = compose.onNodeWithTag("discover-list")
        for (id in BUNDLED_PLUGIN_IDS) {
            list.performScrollToNode(hasTestTag("discover-$id"))
            compose.onNodeWithTag("discover-$id").assertIsDisplayed()
        }
        list.performScrollToNode(hasTestTag("discover-ai-library"))
        compose.onNodeWithTag("discover-ai-library").performClick()
        waitForTag("plugin-review-ai-library")
        compose.onNodeWithTag("plugin-ready-ai-library").assertDoesNotExist()
        compose.onNodeWithTag("plugin-confirm").assertIsEnabled()
        val all = compose.onNodeWithTag("plugin-grant-all")
        all.performScrollTo().assertIsOn().performClick()
        all.assertIsOff()
        compose.onNodeWithTag("plugin-confirm").assertIsNotEnabled()
        val storage = compose.onNodeWithTag("plugin-grant-storage")
        storage.performScrollTo().assertIsOff().performClick()
        storage.assertIsOn()
        compose.onNodeWithTag("plugin-confirm").assertIsEnabled()
        compose.onNodeWithTag("plugin-cancel").performClick()
        waitForTag("discover-list")
        assertEquals(initial, store.installed.value)
    }

    @Test fun explorerImportShowsFileLinkRestoreAndHelpWithoutSigningIn() {
        compose.onNodeWithTag("tab-Search").performClick()
        waitForSelectedTab("Search")
        compose.onNodeWithTag("discover-import").performClick()
        waitForTag("plugin-import-sheet")
        for (choice in listOf("file", "link", "restore", "help"))
            compose.onNodeWithTag("import-$choice").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("import-link").performScrollTo().performClick()
        compose.onNodeWithTag("plugin-url").performTextInput("https://github.com/example/my-plugins")
        compose.onNodeWithTag("plugin-fetch").performScrollTo().performClick()
        waitForTag("import-browser")
        compose.onNodeWithTag("import-browser").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("plugin-confirm").assertDoesNotExist()
        compose.onNodeWithTag("import-close").performClick()
        waitForTag("discover-list")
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
                // The material choices can wrap. Bring the actual touch target above
                // the floating bottom bar, including on a second row.
                val solid = compose.onNodeWithTag("material-SOLID").performScrollTo()
                val viewport = settings.fetchSemanticsNode().boundsInRoot
                val delta = solid.fetchSemanticsNode().boundsInRoot.center.y - viewport.center.y
                if (delta > 0f) settings.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
                solid.assertIsDisplayed().performClick()
                compose.onNodeWithTag("tab-Settings").assertIsSelected()
                compose.waitUntil(60_000) {
                    runBlocking { graph.settings.settings.first().material == app.semplice.player.data.SurfaceMaterial.SOLID }
                }
                solid.assertIsSelected()
                waitForTag("solid-bottom")
                compose.onNodeWithTag("tab-Songs").performClick()
                dragFromSongsToSearch()
            } finally {
                runBlocking { graph.settings.setGlass(true) }
            }
        }
    }

    @Test fun recreatingExploreKeepsExternalFilterAndPausedTrack() {
        val store = graph.scripts.store
        val views = context.getSharedPreferences("plugin-order", 0)
        val priorView = views.getBoolean("cards", false)
        val pluginId = "example.restore-${java.util.UUID.randomUUID().toString().take(8)}"
        val sample = """
            // @semplice {"id":"$pluginId","name":"Restore","version":"1.0.0","author":"Test","description":"Local sample","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":[]}
            definePlugin({home() {return {title:"Restore"};}});
        """.trimIndent()
        runBlocking {
            val preview = store.preview(sample.encodeToByteArray())
            store.install(preview, emptySet(), graph.scripts.engine::validate)
        }
        try {
            val player = connect()
            val id = trackId(fixture("qa.wav", "audio/wav"))
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            onPlayerLooper { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("tab-Search").performClick()
            waitForSelectedTab("Search")
            val external = "discover-group-EXTERNAL"
            waitForTag(external)
            compose.onNodeWithTag(external).performClick().assertIsSelected()
            waitForTag("discover-$pluginId")
            compose.onNodeWithTag("discover-view").performClick()
            compose.waitForIdle()
            assertEquals(!priorView, views.getBoolean("cards", false))
            repeat(2) {
                compose.activityRule.scenario.recreate()
                waitForTag("tab-Search")
                compose.onNodeWithTag("tab-Search").assertIsSelected()
                compose.onNodeWithTag(external).assertIsSelected()
                assertEquals(!priorView, views.getBoolean("cards", false))
                compose.onNodeWithTag("discover-$pluginId").assertIsDisplayed()
                compose.onNodeWithTag("discover-ai-library").assertDoesNotExist()
                waitForTag("open-full-player")
                assertEquals(id, onPlayerLooper { player.currentMediaItem?.mediaId })
                assertTrue(onPlayerLooper { !player.playWhenReady })
            }
        } finally {
            views.edit().putBoolean("cards", priorView).apply()
            runBlocking { store.remove(pluginId, clearData = true) }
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

    private fun waitForTotal(total: Int) {
        val label = compose.activity.resources.getQuantityString(R.plurals.library_count, total, total)
        try {
            compose.waitUntil(60_000) {
                compose.onAllNodes(hasTestTag("song-list-total") and hasText(label), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            val visible = compose.onAllNodesWithTag("song-list-total", useUnmergedTree = true)
                .fetchSemanticsNodes().map { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
            throw AssertionError("Expected count '$label', visible count nodes $visible", e)
        }
    }

    @Test fun filteredTotalIncludesLaterPagesAndAgreesWithSelectAll() {
        val uri = fixture("qa.wav", "audio/wav")
        val query = "QA-matching-rows"
        val total = 321
        synthetic = true
        val initial = runBlocking(Dispatchers.IO) {
            graph.library.refreshNow()
            graph.db.library().upsertTracks(List(total) { index ->
                Track(id = "qa-synthetic-filter-$index", uri = uri.toString(), title = "$query $index",
                    ownedByApp = true, artist = "QA", album = "Count fixture")
            })
            val selection = app.semplice.player.library.TrackSelection(query = query)
            assertEquals(total, graph.library.selectionCount(selection).first())
            graph.library.count.first()
        }
        waitForTotal(initial)
        compose.onNodeWithTag("songs-search").performClick()
        compose.onNodeWithTag("songs-search-input").performTextReplacement(query)
        waitForTotal(total)
        compose.onNodeWithTag("songs-multiselect").assertIsEnabled().performClick()
        fun awaitSelection(n: Int) = compose.waitUntil(30_000) {
            compose.onAllNodesWithText(compose.activity.getString(R.string.selected_count, n)).fetchSemanticsNodes().isNotEmpty()
        }
        awaitSelection(total)
        compose.onNodeWithTag("songs-select-all").assertIsOn()
            .performClick()
        awaitSelection(0)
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
            waitForTotal(1)
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("track:" + other).fetchSemanticsNodes().isEmpty() }
        }
        compose.onNodeWithTag("songs-search-input").performTextReplacement("definitely-missing-recording")
        waitForTotal(0)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(context.getString(R.string.local_search_empty)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(context.getString(R.string.clear_search)).performClick()
        waitForTag("track:" + other)
        compose.onNodeWithTag("songs-search-input").assertDoesNotExist()
    }

    @Test fun miniPlayerShowsThePausedPositionAndFullPlayerSeeksByAccessibility() {
        val uri = fixture("qa.mp3", "audio/mpeg")
        val id = trackId(uri)
        val player = connect()
        waitForTag("track:$id")
        compose.onNodeWithTag("track:$id").performClick()
        waitPlaying(player, id)
        val duration = onPlayerLooper { player.pause(); player.seekTo(0L); player.duration }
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
        val duration = onPlayerLooper { player.pause(); player.duration }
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
                    runBlocking { graph.settings.editVisual { it.copy(seekStyle = style, seekThicknessDp = 2) } }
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
                    seek.assertHeightIsAtLeast(48.dp)
                    // Sample the unplayed track, away from the thumb, waveform and end caps.
                    // With the same style/theme the extra paint must cover about 10 of 48 dp.
                    runBlocking { graph.settings.editVisual { it.copy(seekThicknessDp = 12) } }
                    compose.waitForIdle()
                    seek.assertHeightIsAtLeast(48.dp)
                    val thick = seek.captureToImage().toPixelMap()
                    assertEquals(middle.height, thick.height)
                    assertEquals(middle.width, thick.width)
                    val probe = thick.width * 3 / 4
                    val changed = (0 until thick.height).count { row ->
                        val a = middle[probe, row]
                        val b = thick[probe, row]
                        maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > .04f
                    }
                    val extra = 48f * changed / thick.height
                    assertTrue("Line width changed by $extra dp for $theme/$style", extra in 7f..13f)
                    seekTo(1f)
                }
            }
        } finally {
            runBlocking {
                graph.settings.setTheme(previous.theme)
                graph.settings.editVisual { it.copy(seekStyle = previous.visual.seekStyle,
                    seekThicknessDp = previous.visual.seekThicknessDp) }
            }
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
        compose.onNodeWithTag("discover-plugins").assertIsDisplayed()
        compose.onNodeWithTag("discover-import").assertIsDisplayed()
        compose.onNodeWithTag("discover-bilibili").assertDoesNotExist()
        assertTrue(graph.pluginSearch.providerIds.isEmpty())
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
            // Decoding is confirmed. Stop the playback clock before synchronizing
            // with Compose so short fixtures cannot advance during the next tap.
            onPlayerLooper { player.pause() }
            if (index == 3) {
                compose.onNodeWithTag("open-full-player").performClick()
                waitForTag("full-player")
                compose.onNodeWithTag("seek").assertIsDisplayed()
                compose.onNodeWithTag("show-queue").performClick()
                waitForTag("queue-list")
                val expected = runBlocking { graph.library.queueTracks(app.semplice.player.library.TrackSelection()).map { it.id }.toSet() }
                awaitPlayer(35_000) { player.mediaItemCount == expected.size }
                val actual = onPlayerLooper { List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId } }
                assertEquals(expected, actual.toSet())
                assertEquals(expected.size, actual.size)
                assertTrue(actual.containsAll(fixtures.map(::trackId)))
            }
        }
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
        waitForTotal(runBlocking { graph.library.count.first() })
        val index = runBlocking {
            graph.library.queueTracks(app.semplice.player.library.TrackSelection()).indexOfFirst { it.id == "qa-synthetic-99" }
        }
        check(index >= 0)
        val home = runBlocking { graph.settings.settings.first() }
        compose.onNodeWithTag("song-list").performScrollToIndex(index + if (home.showHistoryShortcut || home.showDownloadsShortcut) 1 else 0)
        waitForTag("track:qa-synthetic-99")
        val start = SystemClock.elapsedRealtime()
        // Software rendering can take longer than the 24-second WAV. Its
        // natural end should not look like a track change caused by navigation.
        val repeat = onPlayerLooper { player.repeatMode }
        try {
            onPlayerLooper { player.repeatMode = Player.REPEAT_MODE_ONE }
            compose.onNodeWithTag("track:qa-synthetic-99").performClick()
            waitPlaying(player, "qa-synthetic-99")
            compose.onNodeWithTag("tab-Search").performClick()
            waitForSelectedTab("Search")
            waitPlaying(player, "qa-synthetic-99")
            compose.onNodeWithTag("tab-Songs").performClick()
            waitForSelectedTab("Songs")
            waitForTag("track:qa-synthetic-99")
            waitPlaying(player, "qa-synthetic-99")
        } finally {
            onPlayerLooper {
                player.pause()
                player.repeatMode = repeat
            }
        }
        Log.i("SempliceQA", "10,000-row smoke: index 100 rendered and restored after tab switch in " +
            (SystemClock.elapsedRealtime() - start) + " ms")
        val z = "track:qa-synthetic-z"
        val position = runBlocking { graph.library.alphabet(TrackOrder.TITLE).first()["Z"] }
        check(position != null && position > 9_000)
        // Tap the rendered Z rather than guessing its touch coordinate from the
        // outer rail, whose height changes when the mini-player appears.
        compose.onNodeWithTag("alphabet-letter-Z").performTouchInput { click(center) }
        try {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(z).fetchSemanticsNodes().isNotEmpty() }
        } catch (error: Throwable) {
            throw AssertionError("Z target rank=$position, available=" +
                runBlocking { graph.library.track("qa-synthetic-z")?.available } +
                ", visible=" + compose.onAllNodesWithText("Benchmark", substring = true).fetchSemanticsNodes().take(8)
                    .map { it.config.toString().take(130) }, error)
        }
    }

    @Test fun libraryChipsOnlyReorderInEditorAndPreserveCurrentCategory() {
        runBlocking { graph.settings.setLibraryOrder(LibraryCategory.entries, default = LibraryCategory.FAVORITES) }
        try {
            compose.onNodeWithTag("tab-Library").performClick()
            val strip = compose.onNodeWithTag("library-category-strip")
            LibraryCategory.entries.forEach { compose.onNodeWithTag("library-" + it.name).assertIsDisplayed() }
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
            compose.onNodeWithTag("library-FAVORITES").assertIsSelected()
            compose.onNodeWithTag("library-edit-tabs").performClick()
            compose.onNodeWithTag("category-default-ARTISTS").performClick()
            compose.onNodeWithTag("category-show-ALBUMS").performClick()
            compose.onNodeWithTag("save-library-order").performClick()
            compose.waitUntil(10_000) { LibraryCategory.ALBUMS in runBlocking { graph.settings.settings.first().hiddenLibraryCategories } }
            compose.onNodeWithTag("library-ALBUMS").assertDoesNotExist()
            compose.onNodeWithTag("library-ARTISTS").assertIsSelected()
        } finally {
            runBlocking { graph.settings.setLibraryOrder(LibraryCategory.entries, default = LibraryCategory.FAVORITES) }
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
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Backdrop —", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("licenses-list").performScrollToIndex(12)
            compose.onNodeWithTag("licenses-list").performScrollToIndex(0)
            compose.onNodeWithText("Backdrop —", substring = true).assertIsDisplayed()
        } finally {
            runBlocking {
                prefs.bindTheme(SystemThemeSlot.DAY, ThemePack.LIGHT)
                prefs.bindTheme(SystemThemeSlot.NIGHT, ThemePack.DARK)
                prefs.setTheme(ThemeMode.SYSTEM)
            }
        }
    }

    @Test fun queueShowsTheSelectedModeAndClearingAllRequiresConfirmation() {
        val player = connect()
        val uri = fixture("qa.mp3", "audio/mpeg")
        val item = runBlocking { requireNotNull(graph.library.track(trackId(uri))).asMediaItem() }
        compose.runOnIdle {
            player.setMediaItems(listOf(item, item))
            player.shuffleModeEnabled = false
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.prepare()
            player.pause()
        }
        waitForTag("mini-queue")
        assertPageBehindControls()
        compose.onNodeWithTag("mini-queue").performClick()
        waitForTag("queue-mode")
        compose.onNodeWithTag("playback-mode-notice").assertDoesNotExist()
        compose.onNodeWithTag("queue-mode").performClick()
        waitForTag("playback-mode-notice")
        compose.onNodeWithTag("playback-mode-notice").assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.repeat_all)).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(3_100)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("playback-mode-notice").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("queue-edit").performClick()
        compose.onNodeWithTag("queue-select-all").assertIsOn()
        compose.onNodeWithTag("queue-remove-batch").performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.queue_clear_confirm)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.cancel)).performClick()
        compose.runOnIdle { assertEquals(2, player.mediaItemCount) }
        compose.onNodeWithTag("queue-remove-batch").performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.remove)).performClick()
        compose.waitUntil(20_000) { compose.runOnIdle { player.mediaItemCount == 0 && !player.isPlaying } }
        assertTrue(context.contentResolver.openInputStream(uri)!!.use { it.read() >= 0 })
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
            compose.onNodeWithTag("queue-select-all").assertIsOn()
            compose.onNodeWithTag("queue-select:" + keys[1]).assertIsOn().performClick()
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
            compose.onNodeWithText(compose.activity.getString(R.string.remove)).performClick()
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
            compose.onNodeWithTag("volume-speed").performClick()
            compose.onNodeWithTag("player-audio-effects").performScrollTo().performClick()
            compose.waitUntil(30_000) {
                val state = graph.effects.state.value
                state.session > 0 && !state.connecting
            }
            val state = graph.effects.state.value
            if (state.canEdit && state.bands.isNotEmpty()) {
                compose.onNodeWithContentDescription(context.getString(R.string.effects_equalizer)).performClick()
                compose.waitUntil(10_000) { graph.effects.state.value.enabled }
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
            onPlayerLooper { player.pause(); player.seekTo(450L) }
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-controls")
            compose.onNodeWithTag("player-ai").assertDoesNotExist()
            compose.onNodeWithTag("player-more").performClick()
            compose.onNodeWithTag("player-edit-lyrics").assertDoesNotExist()
            compose.onNodeWithTag("lyric-bilingual").assertDoesNotExist()
            compose.onNodeWithTag("player-playlist").assertIsDisplayed()
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithTag("player-lyrics-tools").performClick()
            compose.onNodeWithTag("player-ai-transcribe").assertDoesNotExist()
            compose.onNodeWithTag("lyric-bilingual").assertIsDisplayed()
            compose.onNodeWithTag("player-edit-lyrics").performClick()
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

    private suspend fun useBackdrops(settings: AppSettings?) {
        graph.settings.setBackground(ThemePack.LIGHT, settings?.lightBackground)
        graph.settings.setBackground(ThemePack.DARK, settings?.darkBackground)
    }

    @Test fun settingsOwnAudioPermissionAndLanguageAndThemeSurviveRecreation() {
        val original = runBlocking { graph.settings.settings.first() }
        val locales = AppCompatDelegate.getApplicationLocales()
        try {
            // Check the solid palette separately from the colors of the default wallpaper.
            runBlocking {
                useBackdrops(null)
                graph.settings.editVisual { it.copy(wallpapers = emptyMap()) }
            }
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
            assertBackground(light = true)
            chooseTheme("DARK")
            assertBackground(light = false)
            compose.activityRule.scenario.recreate()
            waitForTag("settings-THEME")
            assertBackground(light = false)
            compose.onNodeWithTag("theme-DARK").assertIsSelected()
        } finally {
            runBlocking {
                graph.settings.setTheme(original.theme)
                graph.settings.bindTheme(SystemThemeSlot.DAY, original.dayTheme)
                graph.settings.bindTheme(SystemThemeSlot.NIGHT, original.nightTheme)
                graph.settings.editVisual { original.visual }
                useBackdrops(original)
            }
            compose.runOnUiThread { AppCompatDelegate.setApplicationLocales(locales) }
        }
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
        // Wait for the committed DataStore value and the selection semantics. Shader
        // compilation on a software renderer can exceed the ordinary 5-second timeout.
        fun waitForLayout(layout: app.semplice.player.data.PlayerLayout) {
            compose.waitUntil(60_000) {
                visual().playerLayout == layout &&
                    compose.onAllNodes(hasTestTag("cover-layout-" + layout.name) and isSelected())
                        .fetchSemanticsNodes().isNotEmpty()
            }
        }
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
            onPlayerLooper { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-cover")
            compose.onNodeWithTag("player-cover").performClick()
            waitForTag("large-cover-round-true")
            compose.onNodeWithTag("cover-mode-SPECTRUM").assertDoesNotExist()
            compose.onNodeWithTag("cover-layout-VINYL").assertDoesNotExist()
            for (layout in app.semplice.player.data.PlayerLayout.choices) {
                compose.onNodeWithTag("cover-layout-" + layout.name).performScrollTo().performClick()
                waitForLayout(layout)
                compose.onNodeWithTag("cover-mode-STATIC").assertIsSelected()
            }
            compose.onNodeWithTag("large-cover-round-true").performScrollTo().performClick()
            compose.waitUntil(60_000) { visual().playerCoverIsRound }
            assertTrue(!visual().roundCover)
            compose.onNodeWithTag("cover-spectrum").performScrollTo().performClick()
            waitForTag("spectrum-options")
            compose.onNodeWithTag("cover-mode-VINYL").performScrollTo().performClick()
            compose.waitUntil(60_000) { visual().coverPresentation == app.semplice.player.data.CoverPresentation.VINYL }
            assertTrue(visual().staticSpectrum && !visual().vinylSpectrum)
            for (layout in app.semplice.player.data.PlayerLayout.choices) {
                compose.onNodeWithTag("cover-layout-" + layout.name).performScrollTo().performClick()
                waitForLayout(layout)
                compose.onNodeWithTag("cover-mode-VINYL").assertIsSelected()
            }
            compose.onNodeWithTag("cover-done").performClick()
            // The whole cover is one accessibility action. The tonearm is drawn inside it.
            compose.onNodeWithTag("vinyl-tonearm", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("player-timer").assertDoesNotExist()
            compose.onNodeWithTag("volume-speed").performClick()
            compose.onNodeWithTag("playback-schedule").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("player-timer").performScrollTo().performClick()
            compose.onNodeWithTag("sleep-at-end").performScrollTo().assertIsDisplayed()
        } finally {
            runBlocking { graph.settings.editVisual { saved } }
        }
    }

    @Test fun missingCoverFollowsTheAppThemeAndYieldsToCustomArtwork() {
        val player = connect()
        val original = runBlocking { graph.settings.settings.first() }
        val id = trackId(fixture("qa.wav", "audio/wav"))
        val custom = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.MAGENTA) }
        val bytes = ByteArrayOutputStream().use { out -> custom.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
        try {
            runBlocking {
                useBackdrops(null)
                graph.settings.editVisual { AppSettings().visual.copy(
                    coverPresentation = app.semplice.player.data.CoverPresentation.STATIC, playerRoundCover = false,
                ) }
            }
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            onPlayerLooper { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-cover")
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                runBlocking { graph.settings.setTheme(mode) }
                checkLegacyMark(mode == ThemeMode.DARK)
            }
            runBlocking { useBackdrops(AppSettings()) }
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                runBlocking { graph.settings.setTheme(mode) }
                checkLegacyMark(mode == ThemeMode.DARK, onWallpaper = true)
            }
            runBlocking { graph.covers.setOverride(id, bytes) }
            checkPlayerCover(custom)
            runBlocking { graph.covers.clearOverride(id) }
            checkLegacyMark(true, onWallpaper = true)
        } finally {
            runBlocking {
                graph.covers.clearOverride(id)
                useBackdrops(original)
                graph.settings.setTheme(original.theme)
                graph.settings.editVisual { original.visual }
            }
        }
    }

    private fun checkLegacyMark(dark: Boolean, onWallpaper: Boolean = false) {
        var last = ""
        fun matches(): Boolean {
            val pixels = compose.onNodeWithTag("player-cover").captureToImage().toPixelMap()
            val background = pixels[pixels.width / 6, pixels.height / 2].luminance()
            val center = (8..24).flatMap { x -> (8..24).map { y ->
                pixels[x * pixels.width / 32, y * pixels.height / 32].luminance()
            } }
            // A translucent tile over the default gradient must keep a legible mark too.
            val mark = if (dark) center.max() else center.min()
            val contrast = (maxOf(mark, background) + .05f) / (minOf(mark, background) + .05f)
            last = "dark=$dark wallpaper=$onWallpaper ink=$mark background=$background contrast=$contrast"
            return contrast >= 4.5f && if (dark) mark > .65f && (onWallpaper || background < .22f)
                else mark < .22f && (onWallpaper || background > .55f)
        }
        try {
            compose.waitUntil(30_000) { matches() }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Missing cover mark failed contrast check ($last)", failure)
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
        // The splash screen can be idle while the first settings snapshot is still loading.
        waitForTag("tab-Settings")
        compose.onNodeWithTag("tab-Settings").performClick()
        waitForTag("settings-root")
        val settings = compose.onNodeWithTag("settings-root")
        settings.performScrollToNode(hasTestTag("settings-open-ABOUT"))
        // The last row may already be visible through the floating controls. Scroll to the end
        // before checking that the content padding lets the entire row clear the controls.
        val height = settings.fetchSemanticsNode().boundsInRoot.height
        settings.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, height) }
        assertPageBehindControls()
        val about = compose.onNodeWithTag("settings-open-ABOUT").assertIsDisplayed()
        assertTrue(about.fetchSemanticsNode().boundsInRoot.bottom <
            compose.onNodeWithTag("bottom-chrome").fetchSemanticsNode().boundsInRoot.top)
        about.performClick()
        waitForTag("settings-open-UPDATE")
        compose.onNodeWithTag("settings-open-UPDATE").performClick()
        waitForTag("update-check")
        compose.onNodeWithTag("update-install").assertDoesNotExist()
        compose.onNodeWithTag("update-progress").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithTag("settings-ABOUT").assertIsDisplayed()
    }

    @Test fun launcherIconIsIndependentAndDoesNotInterruptPlayback() {
        val player = connect()
        val previousRepeat = onPlayerLooper { player.repeatMode }
        val previousTheme = runBlocking { graph.settings.settings.first().theme }
        try {
            runBlocking {
                graph.launcherIcons.reconcile()
                graph.settings.setTheme(ThemeMode.LIGHT)
            }
            val audio = fixture("qa.wav", "audio/wav")
            runBlocking { graph.library.refreshNow() }
            val track = trackId(audio)
            waitForTag("track:$track")
            onPlayerLooper { player.repeatMode = Player.REPEAT_MODE_ALL }
            compose.onNodeWithTag("track:$track").performClick()
            waitPlaying(player, track)
            assertLauncher(".MainActivity", R.mipmap.gram_light)

            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-THEME").performClick()
            val list = compose.onNodeWithTag("settings-THEME")
            list.performScrollToNode(hasTestTag("setting-launcher-icon"))
            val icon = compose.onNodeWithTag("setting-launcher-icon")
            // A partially visible row can still be behind the floating mini player.
            val distance = icon.fetchSemanticsNode().boundsInRoot.center.y - list.fetchSemanticsNode().boundsInRoot.center.y
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
            icon.assertIsDisplayed().performClick()
            waitForTag("launcher-icon-import")
            compose.onNodeWithTag("launcher-icon-import").assertExists()
            compose.onNodeWithTag("launcher-icon-help").performClick()
            compose.onNodeWithTag("launcher-icon-specs").assertExists()
            assertLauncher(".MainActivity", R.mipmap.gram_light)
            assertEquals(LauncherIconMode.LIGHT, runBlocking { graph.settings.settings.first().launcherIcon })
            assertEquals(ThemeMode.LIGHT, runBlocking { graph.settings.settings.first().theme })
            waitPlaying(player, track)
        } finally {
            onPlayerLooper { player.repeatMode = previousRepeat }
            runBlocking {
                graph.launcherIcons.reconcile()
                graph.settings.setTheme(previousTheme)
            }
        }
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

    private fun assertBackground(light: Boolean) {
        val selected = if (light) "theme-LIGHT" else "theme-DARK"
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(selected) and isSelected()).fetchSemanticsNodes().size == 1 }
        val median = rootColorLuminance()
        assertTrue("Theme " + selected + " edge luminance " + median,
            if (light) median > .85f else median < .08f)
    }

    private fun rootColorLuminance(): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        // The exact middle scanline can intersect a section divider. Sample both page margins.
        val edges = (2..8).flatMap { n ->
            listOf(2, pixels.width - 3).map { x -> pixels[x, pixels.height * n / 10].luminance() }
        }.sorted()
        return edges[edges.size / 2]
    }

    private fun benchmarkName(index: Int) = String.format(Locale.ROOT, "Benchmark %05d", index)

}
