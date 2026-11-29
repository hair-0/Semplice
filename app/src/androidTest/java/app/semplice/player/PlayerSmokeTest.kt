package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.library.Track
import app.semplice.player.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph
    private var playerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val media = mutableListOf<Uri>()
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
        compose.onNodeWithTag("tab-Library").assertIsDisplayed()
        compose.onNodeWithTag("tab-Search").performClick()
        waitForTag("search-field")
        compose.onNodeWithTag("tab-Sources").performClick()
        compose.onNodeWithTag("demo-source").assertIsDisplayed()
        if (Build.VERSION.SDK_INT >= 33) {
            compose.onNodeWithTag("tab-Library").performClick()
            compose.onNodeWithContentDescription(context.getString(R.string.settings)).performClick()
            compose.onNodeWithTag("setting-glass").performClick()
            waitForTag("solid-bottom")
            compose.onNodeWithTag("setting-glass").performClick()
            waitForTag("glass-bottom")
        }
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

    @Test fun scrollsAndSearchesTenThousandRowsWhileSwitchingPlayback() {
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
        waitForTag("track:qa-synthetic-97")
        val start = SystemClock.elapsedRealtime()
        compose.onNodeWithTag("tab-Search").performClick()
        waitForTag("search-field")
        compose.onNodeWithTag("search-field").performTextReplacement(benchmarkName(9998))
        compose.onNodeWithTag("search-field").performImeAction()
        waitForTag("track:qa-synthetic-9998")
        val searchMs = SystemClock.elapsedRealtime() - start
        compose.onNodeWithTag("track:qa-synthetic-9998").performClick()
        waitPlaying(player, "qa-synthetic-9998")
        compose.onNodeWithTag("search-field").performTextReplacement(benchmarkName(9999))
        compose.onNodeWithTag("search-field").performImeAction()
        waitForTag("track:qa-synthetic-9999")
        compose.onNodeWithTag("track:qa-synthetic-9999").performClick()
        waitPlaying(player, "qa-synthetic-9999")
        Log.i("SempliceQA", "10,000-row smoke: index 100 rendered, search navigation/text/result took " + searchMs + " ms")
    }

    @Test fun importsAndSearchesDemoCatalog() {
        waitForTag("tab-Sources")
        val id = "emotional-piano"
        compose.onNodeWithTag("tab-Sources").performClick()
        waitForTag("demo-source")
        compose.onNodeWithTag("demo-source").performClick()
        compose.onNodeWithTag("tab-Search").performClick()
        compose.onNodeWithTag("search-sources").performClick()
        waitForTag("download:$id")
        compose.onNodeWithTag("search-field").performTextReplacement("Emotional Piano")
        compose.onNodeWithTag("search-field").performImeAction()
        waitForTag("download:$id")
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
