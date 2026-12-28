package app.semplice.player

import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.ai.WorkflowAuthorization
import app.semplice.player.design.rememberWriteAuthorization
import app.semplice.player.library.TrackTags
import com.kyant.taglib.TagLib
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Empty emulator only. A separate owner must publish exact copies of qa.mp3 under
 * Music/Semplice-QA-<nonce>-<n>.mp3. The operator answers the system dialogs.
 */
class AudioConsentDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver get() = instrumentation.targetContext.contentResolver
    private val original by lazy { instrumentation.context.assets.open("audio/qa.mp3").use { it.readBytes() } }

    private fun fixture(nonce: String, number: Int): Uri {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val name = "Semplice-QA-$nonce-$number.mp3"
        val id = requireNotNull(resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
            "_display_name = ? AND relative_path = ?", arrayOf(name, "Music/"), null)).use {
            assertEquals(1, it.count)
            check(it.moveToFirst())
            it.getLong(0)
        }
        val uri = ContentUris.withAppendedId(collection, id)
        assertOriginal(uri)
        return uri
    }

    private fun assertOriginal(uri: Uri) {
        require(resolver.openFileDescriptor(uri, "r")!!.use { it.statSize } == original.size.toLong())
        assertArrayEquals(original, resolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun denyThenGrantOneFileAndReviewTheNextPair(): Unit = runBlocking(Dispatchers.IO) {
        val nonce = InstrumentationRegistry.getArguments().getString("qaAudioConsent").orEmpty()
        assumeTrue(nonce.matches(Regex("[0-9a-f]{12}")))
        val files = (1..(if (Build.VERSION.SDK_INT >= 30) 3 else 1)).map { fixture(nonce, it) }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val ready = CompletableDeferred<Pair<MainViewModel, WorkflowAuthorization>>()
            scenario.onActivity { activity ->
                val model = ViewModelProvider(activity)[MainViewModel::class.java]
                activity.setContent {
                    val authorize = rememberWriteAuthorization(model)
                    SideEffect { ready.complete(model to authorize) }
                }
            }
            val (model, authorize) = withTimeout(60_000) { ready.await() }
            val tracks = files.map { model.library.indexPublished(it) }
            tracks.forEach { assertFalse(model.fileTags.writeAccess(it, null).writable) }
            var count = 0
            val request: WorkflowAuthorization = { action ->
                check(action is WriteRequest.Consent)
                assertTrue(action.uri in files)
                count++
                withTimeout(180_000) { authorize(action) }
            }
            val tags = TrackTags("Semplice consent $nonce", "QA", "Test")
            val denied = runCatching { model.writeMetadata(tracks.first(), tags, request) }.exceptionOrNull()
            assertEquals(R.string.metadata_write_denied, (denied as? MetadataWriteFailure)?.reason)
            assertEquals(1, count)
            assertOriginal(files.first())
            assertNotEquals(tags.title, model.library.track(tracks.first().id)?.title)
            model.writeMetadata(tracks.first(), tags, request)
            assertEquals(2, count)
            if (Build.VERSION.SDK_INT >= 30) {
                var reviewed = false
                model.requestBatchAccess(tracks.drop(1).map { it.id }, false, request) {
                    assertEquals(2, it)
                    reviewed = true
                }
                assertTrue(reviewed)
                assertEquals(3, count)
                for (track in tracks.drop(1)) model.writeMetadata(track, tags, { error("Grant was not reused") })
            }
            for (file in files) {
                val fd = requireNotNull(resolver.openFileDescriptor(file, "r")).detachFd()
                assertEquals(tags.title, TagLib.getMetadata(fd, false)?.propertyMap?.get("TITLE")?.firstOrNull())
            }
        }
    }
}
