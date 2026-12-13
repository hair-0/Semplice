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
import app.semplice.player.plugins.BiliArtwork
import app.semplice.player.sources.AudioType
import com.kyant.taglib.TagLib
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
                graph.fileTags.write(track, uri, track.tags().copy(title = "Ignored"),
                    cover = source, textFields = emptySet()) {}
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

    @Test fun legacyDownloadNeedsConfirmationAndDoubleChecksExistingAndSupersededFiles(): Unit = runBlocking {
        withAudio { audio, task, uri ->
            assertFalse(audio.embed(uri, task, null))
            audio.publish(uri)
            val track = graph.library.indexPublished(uri)
            val dao = graph.db.organizing()
            val initial = graph.settings.settings.first().youtubeEnabled
            val video = UUID.randomUUID().toString().replace("-", "").take(11)
            val row = PublishedDownload(task.sourceId, "$video:$video", track.id)
            val submitted = mutableListOf<PublishedDownload>()
            var fetched = 0
            val worker = DownloadCovers(context, fetch = { _, _ -> fetched++; jpeg(Color.BLUE) }, submit = { submitted.add(it) })
            try {
                graph.settings.setYoutubeEnabled(true)
                dao.savePublished(row)
                val preview = worker.preview(listOf(row)) {}
                assertEquals(1, preview.size)
                assertEquals("https://i.ytimg.com/vi/$video/hqdefault.jpg", preview.single().preview)
                assertEquals(0, fetched)
                assertFalse(audio.hasPicture(uri))
                // The user picked a custom cover while the review was open.
                graph.covers.setOverride(track.id, jpeg(Color.GREEN))
                worker.enqueue(preview)
                assertTrue(submitted.isEmpty())
                graph.covers.clearOverride(track.id)
                worker.enqueue(preview)
                val pending = submitted.single()
                assertEquals(CoverStatus.PENDING, pending.coverStatus)
                assertNull(worker.repair(pending.copy(coverToken = "old")))
                assertEquals(0, fetched)
                assertEquals(CoverStatus.EMBEDDED, worker.repair(pending))
                assertEquals(1, fetched)
                assertTrue(audio.hasPicture(uri))
                dao.finishCover(checkNotNull(pending.coverToken), CoverStatus.EMBEDDED.name)
                val completed = checkNotNull(dao.publication(row.sourceId, row.trackId))
                assertNull(completed.coverToken)
                assertTrue(worker.preview(listOf(completed)) {}.isEmpty())
            } finally {
                graph.settings.setYoutubeEnabled(initial)
                graph.covers.clearOverride(track.id)
                graph.library.deletedFile(track)
            }
        }
    }

    @Test fun bothImageCdnsCanSupplyJpegButCrossProviderRedirectsAreRejected(): Unit = runBlocking {
        val image = jpeg(Color.BLUE)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
            if (request.url.encodedPath == "/redirect") builder.code(302)
                .header("Location", "https://i.ytimg.com/cover.jpg").body("".toResponseBody()).build()
            else builder.code(200).body(image.toResponseBody()).build()
        }.build()
        val art = BiliArtwork(client)
        assertNotNull(art.forEmbedding("https://i.ytimg.com/test.jpg"))
        assertNotNull(art.forEmbedding("http://i1.hdslb.com/test.jpg"))
        assertNull(art.forEmbedding("https://i1.hdslb.com/redirect"))
    }
}
