package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import org.junit.After

/** Real MediaSession fixtures, independent of Compose frame scheduling and layout. */
abstract class PlaybackDeviceFixture {
    protected fun <T> onPlayerLooper(action: () -> T) =
        runBlocking(Dispatchers.Main.immediate) { action() }

    protected fun awaitPlayer(timeout: Long, ready: () -> Boolean) = runBlocking {
        withTimeout(timeout) {
            while (!withContext(Dispatchers.Main) { ready() }) delay(25)
        }
    }

    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val context: Context get() = instrumentation.targetContext
    protected val graph get() = context.sempliceGraph
    private var playerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    protected val media = mutableListOf<Uri>()
    private val indexedFixtures = mutableMapOf<String, String>()
    protected val createdPlaylists = mutableListOf<Long>()
    protected var synthetic = false

    @After
    fun cleanFixtures() {
        playerFuture?.let { pending ->
            onPlayerLooper {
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
            if (indexedFixtures.isNotEmpty() || synthetic) graph.library.refreshNow()
            // A normal scan preserves unavailable tracks. Only remove the exact MediaStore
            // rows created by this test so another empty-library scenario can run after it.
            for ((id, uri) in indexedFixtures) {
                val row = graph.db.library().track(id) ?: continue
                if (!row.available && row.uri == uri && row.documentUri == null) graph.library.deletedFile(row)
            }
        }
    }

    protected fun connect(): MediaController {
        if (controller != null) return checkNotNull(controller)
        val future = onPlayerLooper {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        playerFuture = future
        return future.get(60, TimeUnit.SECONDS).also { controller = it }
    }

    protected fun waitPlaying(player: MediaController, id: String) {
        // Position and animation updates can keep the UI busy past the end of a short fixture.
        // The controller must be read on its application looper, independently of Compose idleness.
        awaitPlayer(35_000) {
            player.currentMediaItem?.mediaId == id && player.isPlaying && player.playerError == null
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
            val indexed = graph.library.indexPublished(uri)
            indexedFixtures[indexed.id] = indexed.uri
            uri
        }
    }

    protected fun trackId(uri: Uri) = "media:" + MediaStore.getVolumeName(uri) + ":" + uri.lastPathSegment
}
