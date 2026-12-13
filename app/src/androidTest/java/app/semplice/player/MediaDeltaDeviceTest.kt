package app.semplice.player

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.ai.*
import app.semplice.player.data.*
import app.semplice.player.design.CropFrame
import app.semplice.player.design.CoverPreviews
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.SharedAudio
import app.semplice.player.info.*
import app.semplice.player.library.*
import app.semplice.player.sources.AudioType
import com.kyant.taglib.TagLib
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaDeltaDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as Application
    private val graph get() = app.sempliceGraph

    private fun picture(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.setHasAlpha(false)
            bitmap.eraseColor(color)
            CropFrame(turn = 1, y = .5f).export(bitmap)
        } finally { bitmap.recycle() }
    }

    @Test fun selectedHalfSurvivesRotationAndExport() {
        val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        android.graphics.Canvas(bitmap).drawRect(64f, 0f, 128f, 64f, android.graphics.Paint().apply { color = Color.BLUE })
        val left = CropFrame().adjust(128, 64, 1f, dx = .5f)
        fun middle(frame: CropFrame): Int {
            val bytes = frame.export(bitmap)
            val image = checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            return try {
                assertEquals(64, image.width)
                assertEquals(64, image.height)
                image.getPixel(32, 32)
            } finally { image.recycle() }
        }
        try {
            assertEquals(Color.RED, middle(left))
            assertEquals(Color.RED, middle(left.rotate()))
            assertEquals(Color.BLUE, middle(left.copy(x = -.5f).rotate()))
        } finally { bitmap.recycle() }
    }

    @Test fun approvedCoverUsesReviewedBytesAndRejectsChangesAfterEviction(): Unit = runBlocking {
        var calls = 0
        val previews = CoverPreviews { id ->
            calls++
            if (id == "other") ByteArray(4 * 1024 * 1024) else byteArrayOf(calls.toByte())
        }
        val image = previews.bytes("release", true)
        assertSame(image, previews.bytes("release", false))
        assertEquals(1, calls)
        previews.bytes("other", true)
        val changed = runCatching { previews.bytes("release", false) }.exceptionOrNull()
        assertEquals(AiIssue.CHANGED, (changed as? AiFailure)?.issue)
    }

    @Test fun confirmedBiliPictureReplacementVerifiesFileAndRejectsStalePreview(): Unit = runBlocking {
        val model = MainViewModel(app)
        val ai = model.aiEnabled.value
        val write = graph.settings.settings.first().writeFileTags
        val task = DownloadTask("plugin:bilibili", "BV1xx411c7mD:123", "QA ${UUID.randomUUID()}",
            "Bili author", "", "audio/mp4", UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())
        val audio = SharedAudio(app)
        val uri = audio.reserve(task, AudioType.M4A)
        var created: Track? = null
        fun read() = checkNotNull(app.contentResolver.openFileDescriptor(uri, "r")).detachFd()
        try {
            graph.aiTools.profiles.setEnabled(true)
            graph.settings.setWriteFileTags(false)
            audio.open(uri).use { output -> inst.context.assets.open("audio/qa.m4a").use { it.copyTo(output) } }
            val original = picture(Color.RED)
            val replacement = picture(Color.BLUE)
            assertTrue(audio.embed(uri, task, original, "Preserve attribution"))
            audio.publish(uri)
            val track = graph.library.indexPublished(uri)
            created = track
            val candidate = MusicCandidate(track.tags(), track.durationMs, "Test source", AiChange.Cover("preview"))
            val firstTarget = model.coverTarget(track.id)
            // The downloads audit may rediscover the same embedded thumbnail while the dialog is open.
            graph.covers.invalidate(track.id)
            assertEquals("refresh invalidated review", firstTarget.revision, graph.covers.version(track.id))
            assertNotNull("picture could not be read", firstTarget.artwork)
            assertEquals("unstable embedded cover identity", firstTarget.artwork, graph.fileTags.pictureStamp(track))
            assertEquals(MainViewModel.AiApplied.LOCAL, model.applyAiChange(track, candidate,
                coverBytes = { replacement }, replacement = firstTarget))
            assertTrue(graph.covers.hasOverride(track.id))
            assertArrayEquals(original, TagLib.getPictures(read()).orEmpty().single().data)
            val mismatch = runCatching {
                model.applyAiChange(track, candidate, true, coverBytes = { original }, replacement = firstTarget)
            }.exceptionOrNull()
            assertEquals(AiIssue.CHANGED, (mismatch as? AiFailure)?.issue)
            val now = model.coverTarget(track.id)
            assertEquals("local cover modified original", firstTarget.artwork, now.artwork)
            assertNotEquals("local cover did not change revision", firstTarget.revision, now.revision)
            assertEquals(MainViewModel.AiApplied.FILE,
                model.applyAiChange(track, candidate, true, coverBytes = { replacement }, replacement = now))
            assertFalse(graph.covers.hasOverride(track.id))
            assertArrayEquals(replacement, TagLib.getPictures(read()).orEmpty().single().data)
            assertEquals("Preserve attribution", TagLib.getMetadata(read(), false)?.propertyMap?.get("COMMENT")?.single())
            assertTrue(Color.blue(checkNotNull(CoverCache(app).load(track, 128)).getPixel(0, 0)) > 200)
            val duplicate = runCatching {
                graph.fileTags.write(track, uri, track.tags(), cover = original, textFields = emptySet()) {}
            }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (duplicate as? TagWriteException)?.failure)
            val changed = runCatching {
                graph.fileTags.write(track, uri, track.tags(), cover = original, textFields = emptySet(),
                    replaceArtwork = now.artwork) {}
            }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (changed as? TagWriteException)?.failure)
            assertArrayEquals(replacement, TagLib.getPictures(read()).orEmpty().single().data)
            audio.validate(uri)
        } finally {
            created?.let { graph.covers.clearOverride(it.id); graph.library.deletedFile(it) }
            app.contentResolver.delete(uri, null, null)
            graph.aiTools.profiles.setEnabled(ai)
            graph.settings.setWriteFileTags(write)
        }
    }

    @Test fun statisticsUseLiveTagsAndLastSnapshotWithoutChangingTotals(): Unit = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(app, SempliceDatabase::class.java).build()
        try {
            val history = db.listening()
            val track = Track("a", "content://track/a", title = "Original", artist = "Old", album = "Snapshot")
            db.library().upsertTracks(listOf(track))
            history.save(ListeningDay("1", 10, track.id, track.title, track.artist, track.album, 30000, 1))
            history.save(ListeningDay("2", 10, track.id, "Later", track.artist, track.album, 10000, 0))
            LibraryRepository(app, db).saveMetadata(track.id, TrackTags("Edited", "New", "Record"))
            val totals = history.totals(10, "track").first().single()
            assertEquals("Edited", totals.label)
            assertEquals("a", totals.sampleTrackId)
            assertEquals(40000L, totals.elapsed)
            assertEquals(1, totals.plays)
            assertEquals("New", history.totals(10, "artist").first().single().label)
            assertEquals("Record", history.totals(10, "album").first().single().label)
            db.library().deleteTrack(track.id)
            assertEquals("Later", history.totals(10, "track").first().single().label)
        } finally { db.close() }
    }

    @Test fun linkedArtistOnlyAndOfflinePortrait(): Unit = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(app, SempliceDatabase::class.java).build()
        val uid = "artist:mb:" + UUID.randomUUID()
        var enabled = false
        var hits = 0
        val source = object : MusicInfoProvider {
            override suspend fun search(kind: String, name: String, artist: String) = InfoPage()
            override suspend fun details(item: InfoEntry) = InfoPage()
            override suspend fun portrait(uid: String): PortraitBytes {
                hits++
                return PortraitBytes(picture(Color.GREEN), PhotoCredit("Test author", "CC0",
                    "https://commons.wikimedia.org/wiki/File:Example.jpg"))
            }
        }
        val cache = ArtistPhotos(app, db.info(), source) { enabled }
        try {
            val track = Track("a", "content://track/a", title = "Song", artist = "Artist")
            db.library().upsertTracks(listOf(track))
            assertNull(cache.load(uid, "a", 64))
            MusicInfoRepository(app, db, graph.settings, source).bind(listOf(track), InfoEntry(uid, "Artist"))
            assertNull(cache.load(uid, "a", 64))
            enabled = true
            assertNull(cache.load(uid, "different ID", 64))
            assertEquals(0, hits)
            assertEquals("CC0", cache.load(uid, "a", 64)?.credit?.license)
            enabled = false
            assertEquals("Test author", cache.load(uid, "a", 64)?.credit?.author)
            assertEquals(1, hits)
        } finally {
            java.io.File(app.cacheDir, "artist-portraits/" + hashInfo(uid)).delete()
            db.close()
        }
    }
}
