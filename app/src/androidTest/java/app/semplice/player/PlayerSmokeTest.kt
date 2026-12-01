package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.library.Track
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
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
        val preferred = if (Build.VERSION.SDK_INT >= 33) "glass-bottom" else "solid-bottom"
        waitForTag(preferred)
        compose.onNodeWithTag("tab-Songs").assertIsSelected()
        compose.onNodeWithTag("tab-Library").assertIsDisplayed()
        dragFromSongsToSearch()
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                compose.onNodeWithTag("tab-Settings").performClick()
                compose.onNodeWithTag("settings-open-THEME").performClick()
                compose.onNodeWithTag("setting-glass").performClick()
                waitForTag("solid-bottom")
                compose.onNodeWithTag("tab-Songs").performClick()
                dragFromSongsToSearch()
            } finally {
                runBlocking { graph.settings.setGlass(true) }
            }
        }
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
        compose.onNodeWithTag("search-placeholder").assertIsDisplayed()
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
                val count = compose.runOnIdle { player.mediaItemCount }
                assertEquals(4, count)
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
            delay(850) // Let the provider's debounced rescan finish before adding synthetic rows.
            graph.library.refreshNow()
            synthetic = true
            (0 until 10_000).chunked(256).forEach { group ->
                graph.db.library().upsertTracks(group.map { n ->
                    Track(id = "qa-synthetic-$n", uri = uri.toString(), title = benchmarkName(n),
                        artist = "Semplice QA", album = "Benchmark", albumKey = "qa",
                        folderKey = "qa", folder = "QA", durationMs = 24_000)
                })
            }
        }
        waitForTag("track:qa-synthetic-0")
        compose.onNodeWithTag("song-list").performScrollToIndex(100)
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
    }

    @Test fun searchUsesOnlyThePluginEntryAndBackReturnsToSearch() {
        compose.onNodeWithTag("tab-Search").performClick()
        compose.onNodeWithTag("search-field").assertDoesNotExist()
        compose.onNodeWithTag("search-manage-plugins").performClick()
        compose.onNodeWithTag("tab-Settings").assertIsSelected()
        waitForTag("plugin-placeholder")
        compose.onNodeWithTag("demo-source").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithTag("tab-Search").assertIsSelected()
        waitForTag("search-placeholder")
        assertTrue(graph.pluginSearch.providerIds.isEmpty())
    }

    @Test fun settingsOwnAudioPermissionAndLanguageAndThemeSurviveRecreation() {
        try {
            compose.onNodeWithTag("setting-audio-permission").assertDoesNotExist()
            compose.onNodeWithTag("tab-Library").performClick()
            compose.onNodeWithTag("setting-audio-permission").assertDoesNotExist()
            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-BASIC").performClick()
            compose.onNodeWithTag("setting-audio-permission").assertIsDisplayed()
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
            compose.onNodeWithTag("setting-theme-mode").assertTextContains("Dark")
        } finally {
            runBlocking { graph.settings.setTheme(ThemeMode.SYSTEM) }
            compose.runOnUiThread { AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList()) }
        }
    }

    @Test fun playlistCanPickSongsFromLibraryButNotFromTheSongsTab() {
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
        compose.onNodeWithText(context.getString(R.string.add_to_playlist)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.add_to_queue)).performClick()
        compose.onNodeWithTag("tab-Library").performClick()
        compose.onNodeWithTag("library-PLAYLISTS").performClick()
        compose.onNodeWithText(name).performClick()
        compose.onNodeWithTag("playlist-add-songs").performClick()
        waitForTag("playlist-pick:$track")
        compose.onNodeWithTag("playlist-pick:$track").performClick()
        compose.onNodeWithTag("playlist-picker-done").performClick()
        waitForTag("track:$track")
        assertEquals(listOf(track), runBlocking { graph.db.library().playlistTracksForQueue(playlist).map { it.id } })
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
            assertLauncher(".MainActivity", R.mipmap.ic_launcher)

            compose.onNodeWithTag("tab-Settings").performClick()
            compose.onNodeWithTag("settings-open-THEME").performClick()
            chooseIcon("DARK", ".LauncherDark", R.mipmap.ic_launcher_dark)
            assertEquals(ThemeMode.LIGHT, runBlocking { graph.settings.settings.first().theme })
            waitPlaying(player, track)
            compose.activityRule.scenario.recreate()
            waitForTag("setting-launcher-icon")
            assertLauncher(".LauncherDark", R.mipmap.ic_launcher_dark)
            assertEquals(LauncherIconMode.DARK, runBlocking { graph.settings.settings.first().launcherIcon })

            chooseIcon("LIGHT", ".MainActivity", R.mipmap.ic_launcher)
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
    }

    private fun chooseTheme(value: String) {
        compose.onNodeWithTag("setting-theme-mode").performClick()
        compose.onNodeWithTag("theme-$value").performClick()
        val label = if (value == "LIGHT") "Light" else "Dark"
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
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
            uri
        }
    }

    private fun trackId(uri: Uri) = "media:" + MediaStore.getVolumeName(uri) + ":" + uri.lastPathSegment
    private fun benchmarkName(index: Int) = String.format(Locale.ROOT, "Benchmark %05d", index)

}
