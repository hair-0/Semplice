package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule

abstract class PlayerSmokeFixture {
    @get:Rule val compose = createAndroidComposeRule<PlayerActivity>()
    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val context: Context get() = instrumentation.targetContext
    protected val graph get() = context.sempliceGraph
    private var playerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    protected val media = mutableListOf<Uri>()
    protected val createdPlaylists = mutableListOf<Long>()
    protected var synthetic = false

    @After
    fun cleanFixtures() {
        playerFuture?.let { pending ->
            compose.runOnUiThread {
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

    protected fun connect(): MediaController {
        if (controller != null) return checkNotNull(controller)
        val future = compose.runOnUiThread {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        playerFuture = future
        return future.get(60, TimeUnit.SECONDS).also { controller = it }
    }

    protected fun waitPlaying(player: MediaController, id: String) {
        // Position and animation updates can keep the UI busy past the end of a short fixture.
        // The controller must be read on its application looper, independently of Compose idleness.
        compose.waitUntil(35_000) {
            compose.runOnUiThread { player.currentMediaItem?.mediaId == id && player.isPlaying && player.playerError == null }
        }
    }

    protected fun waitForSelectedTab(tab: String) {
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("tab-$tab").fetchSemanticsNode().config
                .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false }
        }
    }

    protected fun waitForTag(tag: String) {
        compose.waitUntil(60_000) {
            runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }

    protected fun fixture(asset: String, type: String): Uri = runBlocking {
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

    protected fun trackId(uri: Uri) = "media:" + MediaStore.getVolumeName(uri) + ":" + uri.lastPathSegment
}
