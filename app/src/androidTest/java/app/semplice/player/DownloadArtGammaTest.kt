package app.semplice.player

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.PublishedDownload
import app.semplice.player.downloads.CoverStatus
import app.semplice.player.downloads.DownloadCovers
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.coverStatus
import app.semplice.player.downloads.SharedAudio
import app.semplice.player.library.CoverCache
import app.semplice.player.library.Track
import app.semplice.player.library.tags
import app.semplice.player.sources.AudioType
import com.kyant.taglib.TagLib
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadArtGammaTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph

    private fun jpeg(color: Int): ByteArray = ByteArrayOutputStream().use { bytes ->
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
        bytes.toByteArray()
    }

    private fun task() = DownloadTask("plugin:youtube", "aqz-KE-bpKQ:aqz-KE-bpKQ", "QA ${UUID.randomUUID()}",
        "Author", "", "audio/mp4", UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())

    private suspend fun withAudio(block: suspend (SharedAudio, DownloadTask, Uri) -> Unit) {
        val task = task()
        val audio = SharedAudio(context)
        val uri = audio.reserve(task, AudioType.M4A)
        try {
            audio.open(uri).use { out -> instrumentation.context.assets.open("audio/qa.m4a").use { it.copyTo(out) } }
            block(audio, task, uri)
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test fun preserveExistingPictureAndCheckRoundTripOnFreshDownloads(): Unit = runBlocking {
        withAudio { audio, task, uri ->
            val first = jpeg(Color.RED)
            assertTrue(audio.embed(uri, task, first))
            assertTrue(audio.embed(uri, task, jpeg(Color.GREEN)))
            val fd = checkNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
            assertTrue(TagLib.getPictures(fd.detachFd()).orEmpty().single().data.contentEquals(first))
            assertTrue(audio.hasPicture(uri))
            audio.validate(uri)
        }
    }

    @Test fun repairDoesNotRewriteTextAndInvalidatesMissesAndRespectsOverrides(): Unit = runBlocking {
        withAudio { audio, task, uri ->
            assertFalse(audio.embed(uri, task, null, "Original credit"))
            audio.publish(uri)
            val track: Track = graph.library.indexPublished(uri)
            val covers = graph.covers
            val source = jpeg(Color.RED)
            try {
                covers.load(track, 128)
                covers.updateSource(track.id, source)
                assertNotNull(CoverCache(context).load(track, 128))
                covers.setOverride(track.id, jpeg(Color.GREEN))
                val custom = checkNotNull(covers.load(track, 128))
                assertTrue(Color.green(custom.getPixel(0, 0)) > 200)
                covers.clearOverride(track.id)
                covers.updateSource(track.id, null)
                covers.load(track, 128)
                tagWriter(context).write(track, uri, track.tags().copy(title = "Ignored"),
                    cover = source, textFields = emptySet()) {}
                tagWriter(context).write(track, uri, track.tags().copy(title = "Not approved"),
                    year = 2016, textFields = emptySet()) {}
                val readArt = checkNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
                assertArrayEquals(source, TagLib.getPictures(readArt.detachFd()).orEmpty().single().data)
                covers.invalidate(track.id)
                val visible = checkNotNull(covers.load(track, 128))
                assertTrue(Color.red(visible.getPixel(0, 0)) > 200)
                val fd = checkNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
                val tags = checkNotNull(TagLib.getMetadata(fd.detachFd(), false)).propertyMap
                assertEquals(task.title, tags["TITLE"]?.firstOrNull())
                assertEquals(task.artist, tags["ARTIST"]?.firstOrNull())
                assertEquals("Original credit", tags["COMMENT"]?.firstOrNull())
            } finally {
                covers.clearOverride(track.id)
                covers.updateSource(track.id, null)
                graph.library.deletedFile(track)
            }
        }
    }

    @Test fun uninstalledSourceCannotRepairLegacyDownloadsOrLoseStoredPreferences(): Unit = runBlocking {
        withAudio { audio, task, uri ->
            assertFalse(audio.embed(uri, task, null))
            audio.publish(uri)
            val track = graph.library.indexPublished(uri)
            val dao = graph.db.organizing()
            // A local build masks the enabled flag but must keep a full build's saved preference.
            val initial = graph.settings.exportValues()["youtube_enabled"]
            val video = UUID.randomUUID().toString().replace("-", "").take(11)
            val row = PublishedDownload(task.sourceId, "$video:$video", track.id)
            val submitted = mutableListOf<PublishedDownload>()
            var fetched = 0
            val worker = DownloadCovers(context, fetch = { _, _ -> fetched++; jpeg(Color.BLUE) }, submit = { submitted.add(it) })
            try {
                dao.savePublished(row)
                val preview = worker.preview(listOf(row)) {}
                assertFalse(graph.settings.settings.first().youtubeEnabled)
                assertTrue(preview.isEmpty())
                worker.enqueue(preview)
                assertTrue(submitted.isEmpty())
                assertEquals(CoverStatus.FAILED, worker.repair(row))
                assertEquals(0, fetched)
                assertFalse(audio.hasPicture(uri))
                assertEquals(initial, graph.settings.exportValues()["youtube_enabled"])
            } finally {
                graph.covers.clearOverride(track.id)
                graph.library.deletedFile(track)
            }
        }
    }
}
