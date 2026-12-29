package app.semplice.player.script

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.semplice.player.AiApplied
import app.semplice.player.MainViewModel
import app.semplice.player.PlaybackDeviceFixture
import app.semplice.player.library.TrackTags
import app.semplice.player.library.tags
import app.semplice.player.writeMetadata
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class CombinedTagDeviceTest : PlaybackDeviceFixture() {
    private fun cover(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    @Test fun aCombinedFileChangeRestoresEmbeddedAndLocalStateInOneUndo(): Unit = runBlocking(Dispatchers.IO) {
        val app = context.applicationContext as Application
        val store = ViewModelStore()
        val model = withContext(Dispatchers.Main) {
            ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        val id = trackId(fixture("qa.flac", "audio/flac"))
        val history = graph.db.aiRecords()
        val tags = graph.fileTags
        val library = graph.library
        val covers = graph.covers
        try {
            val seed = requireNotNull(library.track(id))
            val before = tags.read(seed)
            val stamp = requireNotNull(tags.pictureStamp(seed))
            val overrides = TrackTags("QA file title", "QA local artist", "QA local album")
            val track = requireNotNull(library.saveMetadata(id, overrides))
            val local = graph.db.library().overrideFor(id)
            covers.setOverride(id, cover(0xffc24648.toInt()))
            val picture = requireNotNull(covers.coverBytes(id))
            val fields = proposedFileFields(track.tags(), overrides, local, before, buildJsonObject {
                put("title", overrides.title)
            })
            assertEquals(setOf("TITLE"), fields)
            model.changeJournal.record(id, track.title, "METADATA_COVER", "qa") {
                covers.editCover(id) {
                    model.writeMetadata(track, overrides, { error("Owned fixture should be writable") },
                        cover = cover(0xff2255bb.toInt()), textFields = fields, replaceArtwork = stamp, expectedFile = before)
                    AiApplied.FILE
                }
            }
            val embedded = tags.read(track)
            assertEquals(overrides.title, embedded.first("TITLE"))
            assertEquals(before.first("ARTIST"), embedded.first("ARTIST"))
            assertEquals(before.first("ALBUM"), embedded.first("ALBUM"))
            assertNotEquals(stamp, tags.pictureStamp(track))
            assertFalse(covers.hasOverride(id))
            val row = history.allChanges().single { it.track == id }
            assertTrue(row.file)
            assertTrue(model.changeJournal.preview(row).second)
            assertEquals(0, model.changeJournal.undo(listOf(row)) { null })
            assertEquals(before, tags.read(track))
            assertEquals(stamp, tags.pictureStamp(track))
            assertEquals(local, graph.db.library().overrideFor(id))
            assertEquals(overrides, library.track(id)?.tags())
            assertArrayEquals(picture, covers.coverBytes(id))
            assertTrue(history.allChanges().none { it.track == id })
        } finally {
            history.allChanges().filter { it.track == id }.forEach { history.delete(it.seq) }
            covers.clearOverride(id)
            withContext(Dispatchers.Main) { store.clear() }
        }
    }
}
