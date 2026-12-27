package app.semplice.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.BackupOptions
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.LyricLine
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpsilonAiDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val graph get() = app.sempliceGraph

    @Test fun undoRestoresOnlyUnchangedTracksAndRemovesParts() = runBlocking(Dispatchers.IO) {
        val store = ViewModelStore()
        val model = withContext(Dispatchers.Main) {
            ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        val dao = graph.db.library()
        val id = "qa-metadata-" + UUID.randomUUID()
        val song = Track(id, "content://test/$id", title = "Before", artist = "A".repeat(320), album = "  Untrimmed  ")
        val records = graph.db.aiRecords()
        val journal = model.changeJournal
        try {
            dao.upsertTracks(listOf(song))
            suspend fun edit() = journal.record(id, song.title, "METADATA", "test") {
                graph.library.saveMetadata(id, TrackTags("After", "Artist", "Album"))
            }
            edit()
            val first = records.allChanges().first { it.track == id }
            assertTrue(journal.preview(first).second)
            assertTrue(records.data(first.seq).isNotEmpty())
            assertEquals(0, journal.undo(listOf(first)) { null })
            assertEquals(song.title, dao.track(id)?.title)
            assertEquals(song.artist, dao.track(id)?.artist)
            assertEquals(song.album, dao.track(id)?.album)
            assertTrue(records.data(first.seq).isEmpty())
            assertNull(dao.overrideFor(id))
            edit()
            val second = records.allChanges().first { it.track == id }
            graph.library.saveMetadata(id, TrackTags("Newer", "", ""))
            assertFalse(journal.preview(second).second)
            assertEquals(1, journal.undo(listOf(second)) { null })
            assertEquals("Newer", dao.track(id)?.title)
        } finally {
            records.allChanges().filter { it.track == id }.forEach { records.delete(it.seq) }
            dao.removeOverride(id)
            dao.deleteTrack(id)
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test fun undoLocalLyricsNeverIncludesAnUnrelatedSidecar(): Unit = runBlocking(Dispatchers.IO) {
        val store = ViewModelStore()
        val model = withContext(Dispatchers.Main) {
            ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        val dao = graph.db.library()
        val id = "qa-local-lyrics-" + UUID.randomUUID()
        val song = Track(id, "content://test/$id", title = "Local")
        val records = graph.db.aiRecords()
        val journal = model.changeJournal
        try {
            dao.upsertTracks(listOf(song))
            val first = listOf(LyricLine(100L, "First draft"))
            val second = listOf(LyricLine(110L, "Second draft"))
            graph.lyrics.saveDraft(id, first)
            journal.record(id, song.title, "LYRICS", "test") { graph.lyrics.saveDraft(id, second) }
            val row = records.allChanges().single { it.track == id }
            assertFalse(row.file)
            assertTrue(journal.preview(row).second)
            assertEquals(0, journal.undo(listOf(row)) { null })
            assertEquals(first, graph.lyrics.load(id, null).lines)
            journal.record(id, song.title, "LYRICS", "test") { graph.lyrics.saveDraft(id, second) }
            graph.lyrics.saveDraft(id, first)
            val stale = records.allChanges().single { it.track == id }
            assertFalse(journal.preview(stale).second)
            assertEquals(1, journal.undo(listOf(stale)) { null })
            assertEquals(first, graph.lyrics.load(id, null).lines)
        } finally {
            graph.lyrics.clear(id)
            records.allChanges().filter { it.track == id }.forEach { records.delete(it.seq) }
            dao.deleteTrack(id)
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test fun reconnectMovedTrackBySampleAndRejectUnsafeArchive() = runBlocking(Dispatchers.IO) {
        val library = graph.db.library()
        val id = "qa-sample-" + UUID.randomUUID()
        val root = File(app.cacheDir, id).apply { mkdirs() }
        val old = File(root, "old.bin").apply { writeBytes(id.toByteArray()) }
        val original = Track(id, Uri.fromFile(old).toString(), title = id, artist = "QA", size = old.length(), durationMs = 9000)
        val target = original.copy(id = "$id-new", title = "Moved", uri = Uri.fromFile(File(root, "new.bin")).toString())
        val zip = File(root, "library.zip")
        val archive = graph.archive.library
        try {
            library.upsertTracks(listOf(original))
            graph.library.saveMetadata(id, TrackTags("Restored", "Artist", "Album"))
            archive.export(Uri.fromFile(zip), BackupOptions(config = false, playlists = false, lyrics = false, art = false))
            library.removeOverride(id)
            library.deleteTrack(id)
            check(old.renameTo(File(root, "new.bin")))
            library.upsertTracks(listOf(target))
            val preview = archive.inspect(Uri.fromFile(zip))
            try {
                val row = preview.matches.single { it.original.id == id }
                assertTrue(row.certain)
                assertEquals(target.id, row.candidates.single().id)
                archive.restore(preview, emptyMap(), false)
                assertEquals("Restored", library.track(target.id)?.title)
                assertEquals(id, File(root, "new.bin").readText())
            } finally { preview.discard() }
            ZipOutputStream(zip.outputStream()).use { out ->
                for (name in listOf("songs.jsonl", "bogus/name.json")) {
                    out.putNextEntry(ZipEntry(name))
                    out.closeEntry()
                }
            }
            assertTrue(runCatching { archive.inspect(Uri.fromFile(zip)) }.isFailure)
        } finally {
            listOf(original.id, target.id).forEach { library.removeOverride(it); library.deleteTrack(it) }
            root.deleteRecursively()
        }
        Unit
    }

    @Test fun importPlaylistTwiceRenamesSecondListAndNeverOpensRemoteUrls() = runBlocking(Dispatchers.IO) {
        val library = graph.db.library()
        val archive = graph.archive.library
        val id = "qa-list-" + UUID.randomUUID()
        val file = File(app.cacheDir, "$id.m3u8")
        try {
            library.upsertTracks(listOf(Track(id, Uri.fromFile(file).toString(), title = id, artist = "Artist", durationMs = 33000)))
            file.writeText("#EXTM3U\n#EXTINF:33,Artist - $id\n./song.mp3\nhttps://example.invalid/missing.mp3\n")
            repeat(2) { n ->
                val preview = archive.inspect(Uri.fromFile(file), id)
                try {
                    assertEquals(n, preview.conflicts)
                    assertTrue(preview.matches.first().certain)
                    assertFalse(preview.matches.last().certain)
                    archive.restore(preview, emptyMap(), false)
                } finally { preview.discard() }
            }
            val lists = library.playlists().first().filter { it.name.startsWith(id) }
            assertEquals(setOf(id, "$id (2)"), lists.map { it.name }.toSet())
            lists.forEach { assertEquals(listOf(id), graph.db.aiRecords().playlistSongs(it.id)) }
        } finally {
            library.playlists().first().filter { it.name.startsWith(id) }.forEach { library.deletePlaylist(it.id) }
            library.deleteTrack(id)
            file.delete()
        }
        Unit
    }
}
