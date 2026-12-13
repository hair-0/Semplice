package app.semplice.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.semplice.player.downloads.*
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.PluginAudioSource
import app.semplice.player.playback.PluginLoadPolicy
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.semplice.player.plugins.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PublicAudioDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph get() = context.sempliceGraph

    @Test fun bigBuckBunny() = verify("YE7VzlLtp-4")
    @Test fun sintel() = verify("eRsGyueVLvQ")
    @Test fun playBigBuckBunny() = verifyOnlinePlayback("YE7VzlLtp-4")
    @Test fun playSintel() = verifyOnlinePlayback("eRsGyueVLvQ")

    // Only remove this fixture's transient download on the opted-in isolated test device.
    private fun coldStart(video: String) {
        java.io.File(context.cacheDir, "youtube-audio").listFiles().orEmpty()
            .filter { it.name.startsWith("$video-") && it.extension in setOf("m4a", "webm") }.forEach { check(it.delete()) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun verifyOnlinePlayback(video: String) = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicPlayback") == "true")
        val previous = graph.settings.settings.first().youtubeEnabled
        try {
            graph.settings.setYoutubeEnabled(true)
            coldStart(video)
            val track = graph.youtube.tracks(video).single()
            val factory = OkHttpDataSource.Factory(graph.pluginHttp).setUserAgent("Mozilla/5.0")
            withContext(Dispatchers.Main) {
                val sources = androidx.media3.datasource.DataSource.Factory {
                    PluginAudioSource(factory.createDataSource(), { graph.settings.settings.first().youtubeEnabled }, graph.youtube::resolveAudio)
                }
                val player = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(sources).setLoadErrorHandlingPolicy(PluginLoadPolicy())).build()
                try {
                    player.volume = 0f
                    player.setMediaItem(track.asMediaItem())
                    player.prepare()
                    player.play()
                    withTimeout(9 * 60_000L) {
                        while (player.currentPosition < 30_000) {
                            if (player.playerError != null) break
                            delay(200)
                        }
                    }
                    assertTrue("Playback failed: " + player.playerError?.errorCodeName + " / " +
                        graph.diagnostics.read().lineSequence().lastOrNull { "youtube_audio" in it }, player.currentPosition >= 30_000)
                    if (player.duration > 90_000) {
                        val position = player.duration / 2
                        player.seekTo(position)
                        withTimeout(45_000L) {
                            while (player.currentPosition < position + 2_000 && player.playerError == null) delay(150)
                        }
                        assertNull("Seeking halfway failed", player.playerError)
                    }
                } finally { player.release() }
            }
        } finally { graph.settings.setYoutubeEnabled(previous) }
    }

    @Test fun commonsBigBuckBunny() = verify("YE7VzlLtp-4", true)
    @Test fun commonsSintel() = verify("eRsGyueVLvQ", true)

    @Test fun successivePublicBilibiliSearchesAndCachedResults() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicSearch") == "true")
        val old = graph.settings.settings.first().bilibiliEnabled
        graph.settings.setBilibiliEnabled(true)
        val cache = SearchPageCache()
        try {
            for (term in listOf("周杰伦 晴天", "五月天 倔強", "Blender Sintel")) {
                val page = cache.search(term, 1) { graph.bilibili.search(term, 1) }
                assertTrue(page.results.isNotEmpty())
                assertEquals(page, cache.search(term, 1) { error("Duplicate request") })
            }
        } finally { graph.settings.setBilibiliEnabled(old) }
    }

    @Test fun publicYoutubeKeywordsAndContinuation() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicSearch") == "true")
        val old = graph.settings.settings.first().youtubeEnabled
        graph.settings.setYoutubeEnabled(true)
        try {
            for (term in listOf("Blender Sintel", "周杰倫 晴天", "初音ミク", "Big Buck Bunny", "Adele Hello")) {
                val first = graph.youtube.search(term, 1)
                assertTrue("No results for $term", first.results.isNotEmpty())
                if (term == "Blender Sintel") {
                    val more = graph.youtube.search(term, requireNotNull(first.nextPage))
                    assertTrue("Continuation repeated page one", more.results.any { row -> first.results.none { it.sourceId == row.sourceId } })
                }
            }
        } finally { graph.settings.setYoutubeEnabled(old) }
    }

    @Test fun publicMusicCatalogsReturnCandidatesForNamedRecordings() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("publicCatalog") == "true")
        val lookup = app.semplice.player.ai.PublicMusicLookup()
        val recordings = listOf(Triple("Hello", "Adele", 295000L), Triple("晴天", "周杰倫", 269000L))
        for ((title, artist, duration) in recordings) {
            val song = app.semplice.player.library.Track("fixture", "content://test", title = title, artist = artist, durationMs = duration)
            val results = lookup.candidates(song, app.semplice.player.ai.AiTask.METADATA)
            assertTrue("No matching catalog entry for $title", results.any { row ->
                row.tags.album.isNotBlank() && app.semplice.player.ai.recordingScore(song, row) >= 8
            })
        }
    }

    private fun verify(video: String, commons: Boolean = false) = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString(if (commons) "publicCommons" else "publicAudio") == "true")
        val old = graph.settings.settings.first().youtubeEnabled
        graph.settings.setYoutubeEnabled(true)
        var testUri: Uri? = null
        val key = "$video:$video"
        val source = "plugin:youtube"
        val token = UUID.randomUUID().toString()
        try {
            if (!commons) coldStart(video)
            val row = graph.youtube.tracks(video).single()
            val copy = if (commons) graph.commonsAudio.find(video).first() else null
            val task = DownloadTask(source, key, row.title, row.artist, copy?.page ?: row.sourceUrl.toString(), "audio/mp4", token,
                updatedAt = System.currentTimeMillis(), artwork = row.artwork?.toString())
            graph.db.downloads().save(task)
            val worker = TestListenableWorkerBuilder<PluginAudioDownloadWorker>(context)
                .setInputData(workDataOf("source" to source, "track" to key, "token" to token)).build()
            withTimeout(9 * 60_000L) { worker.doWork() }
            val saved = requireNotNull(graph.db.downloads().get(source, key))
            assertEquals("Public transfer: " + saved.state + " / " + saved.error + " / " + graph.diagnostics.read().lineSequence().lastOrNull { "youtube_audio" in it }, DownloadStage.COMPLETE, saved.state)
            val uri = Uri.parse(requireNotNull(saved.pendingUri))
            testUri = uri
            if (copy != null) {
                val fd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")).detachFd()
                val savedCredit = com.kyant.taglib.TagLib.getMetadata(fd, false)?.propertyMap?.get("COMMENT")?.singleOrNull()
                assertEquals(copy.attribution, savedCredit)
            }
            val file = requireNotNull(graph.library.track(requireNotNull(saved.trackKey)))
            assertTrue(file.durationMs > 4 * 60_000L && file.size > 64_000)
            if (!commons) {
                assertEquals(row.artist, file.artist)
                val picture = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
                assertTrue("No embedded source cover", com.kyant.taglib.TagLib.getPictures(picture.detachFd()).orEmpty().isNotEmpty())
            }
            for (ms in listOf(0L, file.durationMs / 2, file.durationMs - 10000L)) decodeLocal(uri, ms)
        } finally {
            graph.settings.setYoutubeEnabled(old)
            testUri?.let { context.contentResolver.delete(it, null, null) }
            graph.db.downloads().deleteRecord(token)
        }
    }

    private fun decodeLocal(uri: Uri, ms: Long) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val format = extractor.getTrackFormat(0)
            val decoder = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                extractor.selectTrack(0); extractor.seekTo(ms * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                decoder.configure(format, null, null, 0); decoder.start()
                val info = MediaCodec.BufferInfo()
                repeat(150) {
                    val slot = decoder.dequeueInputBuffer(10000)
                    if (slot >= 0) {
                        val bytes = requireNotNull(decoder.getInputBuffer(slot))
                        val n = extractor.readSampleData(bytes, 0)
                        decoder.queueInputBuffer(slot, 0, n.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                            if (n < 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (n >= 0) extractor.advance()
                    }
                    val out = decoder.dequeueOutputBuffer(info, 10000)
                    if (out >= 0) {
                        decoder.releaseOutputBuffer(out, false)
                        if (info.size > 0 && info.presentationTimeUs >= (ms - 1000).coerceAtLeast(0) * 1000) return
                    }
                }
                fail("No local decoded audio at $ms ms")
            } finally { decoder.release() }
        } finally { extractor.release() }
    }
}
