package app.semplice.player

import android.app.Application
import android.content.ContextWrapper
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.ai.WorkflowAuthorization
import app.semplice.player.library.AudioRename
import app.semplice.player.library.FileTags
import app.semplice.player.library.RenameStatus
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.library.pendingFields
import app.semplice.player.library.readEmbedded
import app.semplice.player.library.renameAudio
import app.semplice.player.library.tags
import app.semplice.player.playback.LyricLine
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real app-owned MediaStore rows. No permission dialogs, user tracks or external services. */
@RunWith(AndroidJUnit4::class)
class MetadataWriteDeviceTest : PlaybackDeviceFixture() {
    private val authorize: WorkflowAuthorization = { throw AssertionError("Unexpected prompt for app-owned media") }

    private fun withModel(test: suspend (MainViewModel) -> Unit): Unit = runBlocking(Dispatchers.IO) {
        val app = context.applicationContext as Application
        val models = ViewModelStore()
        val model = withContext(Dispatchers.Main) {
            ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        try { test(model) }
        finally { withContext(Dispatchers.Main) { models.clear() } }
    }

    private suspend fun track(uri: Uri): Track = requireNotNull(graph.library.track(trackId(uri)))

    @Test fun appOnlyThenFileAndRenamePreserveLibraryAndPlaylistIdentity() = withModel { model ->
        val uri = fixture("qa.mp3", "audio/mpeg")
        val original = track(uri)
        val prior = context.contentResolver.readEmbedded(uri)
        val writer = model.fileTags
        val originalHash = writer.digest(uri)
        val name = writer.info(original).name
        val id = original.id
        val next = TrackTags("试音 " + UUID.randomUUID(), "Semplice QA", "Device test")
        val library = model.library
        val playlist = library.createSelectionPlaylist("QA " + UUID.randomUUID(), listOf(id))
        val lyrics = listOf(LyricLine(0, "Fixture lyric"))
        try {
            library.setPlaylistStar(playlist, true)
            library.toggleFavorite(id)
            graph.lyrics.saveDraft(id, lyrics)
            val local = requireNotNull(library.saveMetadata(id, next))
            assertEquals(next, local.tags())
            assertEquals(prior, context.contentResolver.readEmbedded(uri))
            assertEquals(originalHash, writer.digest(uri))

            // Reopening the editor shows the local values, so the user need not retype anything.
            val selected = pendingFields(next, local.tags(), graph.db.library().overrideFor(id))
            assertEquals(setOf("TITLE", "ARTIST", "ALBUM"), selected)
            val receipt = model.writeMetadata(local, next, authorize, textFields = selected, expectedFile = prior)
            assertEquals(next, context.contentResolver.readEmbedded(uri).tags)
            assertEquals(name, writer.info(local).name)
            assertNotEquals(originalHash, receipt.hash)
            assertEquals(writer.digest(uri), receipt.hash)
            assertTrue(pendingFields(next, next, graph.db.library().overrideFor(id)).isEmpty())

            val change = AudioRename(name, next.title + ".mp3", lyrics = false)
            assertEquals(RenameStatus.RENAMED, model.renameAudio(local, change, receipt, authorize))
            assertEquals(change.after, writer.info(local).name)
            assertEquals(receipt.hash, writer.digest(uri))
            library.refreshNow()
            val scanned = library.indexPublished(uri)
            assertEquals(id, scanned.id)
            assertTrue(scanned.available)
            assertEquals(next, scanned.tags())
            assertEquals(next, context.contentResolver.readEmbedded(uri).tags)
            assertTrue(id in library.favorites.first())
            assertTrue(library.playlists.first().single { it.id == playlist }.starred)
            assertEquals(listOf(id), graph.db.aiRecords().playlistSongs(playlist))
            assertEquals(lyrics, graph.lyrics.load(id, null).lines)
        } finally {
            graph.lyrics.clear(id)
            library.deletePlaylist(playlist)
            if (id in library.favorites.first()) library.toggleFavorite(id)
        }
    }

    @Test fun partialEditPreservesUncheckedLocalAndEmbeddedFieldsAndRejectsOldPreview() = withModel { model ->
        val uri = fixture("qa.flac", "audio/flac")
        val original = track(uri)
        val writer = model.fileTags
        val name = writer.info(original).name
        val seed = TrackTags("Original title", "Original artist", "Original album")
        val first = model.writeMetadata(original, seed, authorize, year = 2023, trackNumber = 9)
        val prior = context.contentResolver.readEmbedded(uri)
        assertEquals(seed, prior.tags)
        val local = seed.copy(title = "Only this title goes to disk", album = "Local album")
        val before = requireNotNull(model.library.saveMetadata(original.id, local))
        val receipt = model.writeMetadata(before, local, authorize, textFields = setOf("TITLE"), expectedFile = prior)
        val external = context.contentResolver.readEmbedded(uri)
        assertEquals(seed.copy(title = local.title), external.tags)
        assertEquals(prior.values - "TITLE", external.values - "TITLE")
        assertEquals(local, model.library.indexPublished(uri).tags())
        assertEquals(setOf("ALBUM"), pendingFields(local, local, graph.db.library().overrideFor(original.id)))

        val live = track(uri)
        val stale = runCatching {
            model.writeMetadata(live, seed, authorize, textFields = setOf("TITLE"), expectedFile = prior)
        }.exceptionOrNull()
        assertEquals(R.string.metadata_file_changed, (stale as? MetadataWriteFailure)?.reason)
        val change = AudioRename(name, "stale-" + UUID.randomUUID() + ".flac", lyrics = false)
        assertEquals(RenameStatus.FAILED, model.renameAudio(live, change, first, authorize))
        assertEquals(name, writer.info(live).name)
        assertEquals(receipt.hash, writer.digest(uri))
        assertEquals(external, context.contentResolver.readEmbedded(uri))
        assertEquals(local, track(uri).tags())
        assertFalse(writer.info(live).recovery)
    }

    @Test fun collisionKeepsBothFilesAndRetryOnlyRenamesTheCommittedAudio() = withModel { model ->
        val uri = fixture("qa.mp3", "audio/mpeg")
        val other = fixture("qa.mp3", "audio/mpeg")
        val writer = model.fileTags
        val source = track(uri)
        val from = writer.info(source).name
        val taken = writer.info(track(other)).name
        val untouched = writer.digest(other)
        assertNotEquals(from, taken)
        val tags = TrackTags("Committed before rename", "QA", "Device test")
        val receipt = model.writeMetadata(source, tags, authorize)
        val collision = AudioRename(from, taken, lyrics = false)
        assertEquals(RenameStatus.COLLISION, model.renameAudio(source, collision, receipt, authorize))
        assertEquals(tags, context.contentResolver.readEmbedded(uri).tags)
        assertEquals(from, writer.info(source).name)
        assertEquals(receipt.hash, writer.digest(uri))
        assertEquals(untouched, writer.digest(other))

        val retry = collision.copy(after = "available-" + UUID.randomUUID() + ".mp3")
        if (model.library.grantedTreeDocument(source.id) == null) {
            val refused = model.renameAudio(source, retry.copy(lyrics = true), receipt) { request ->
                assertTrue(request is WriteRequest.ChooseDocument && request.directoryOnly)
                null
            }
            assertEquals(RenameStatus.DENIED, refused)
            assertEquals(from, writer.info(source).name)
            assertEquals(receipt.hash, writer.digest(uri))
        }
        assertEquals(RenameStatus.RENAMED, model.renameAudio(source, retry, receipt, authorize))
        assertEquals(retry.after, writer.info(source).name)
        assertEquals(receipt.hash, writer.digest(uri))
        assertEquals(taken, writer.info(track(other)).name)
        assertEquals(untouched, writer.digest(other))
    }

    @Test fun diskFailureRollsBackAndLostDatabaseCommitIsRecoveredExactlyOnce(): Unit = runBlocking(Dispatchers.IO) {
        val uri = fixture("qa.mp3", "audio/mpeg")
        val local = requireNotNull(graph.library.saveMetadata(trackId(uri), TrackTags("App only", "QA", "Local")))
        val prior = context.contentResolver.readEmbedded(uri)
        val originalHash = graph.fileTags.digest(uri)
        val next = TrackTags("Persisted in file", "QA", "Committed")
        val sandbox = context.cacheDir.resolve("qa-journal-" + UUID.randomUUID())
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = sandbox
        }
        try {
            val full = FileTags(isolated, afterWrite = { throw IOException("ENOSPC injected after writing") })
            full.onCommitted = { throw AssertionError("Failed file must not be committed") }
            val failed = runCatching { full.write(local, uri, next, expected = prior) {} }.exceptionOrNull()
            assertEquals(TagWriteFailure.SPACE, (failed as? TagWriteException)?.failure)
            assertEquals(originalHash, full.digest(uri))
            assertEquals(prior, context.contentResolver.readEmbedded(uri))
            assertEquals(local.tags(), track(uri).tags())
            assertFalse(full.info(local).recovery)

            val interrupted = FileTags(isolated)
            interrupted.onCommitted = { throw IOException("Injected database outage") }
            val failure = runCatching { interrupted.write(local, uri, next, expected = prior) {} }.exceptionOrNull()
            assertEquals(TagWriteFailure.RECOVERY, (failure as? TagWriteException)?.failure)
            assertTrue(interrupted.info(local).recovery)
            val committed = interrupted.digest(uri)
            assertNotEquals(originalHash, committed)
            assertEquals(next, context.contentResolver.readEmbedded(uri).tags)
            assertEquals(local.tags(), track(uri).tags())

            var count = 0
            val restarted = FileTags(isolated)
            restarted.onCommitted = {
                graph.library.commitFile(it)
                count++
            }
            repeat(2) { restarted.discardPreparations() }
            assertEquals(1, count)
            assertFalse(restarted.info(local).recovery)
            assertEquals(committed, restarted.digest(uri))
            assertEquals(next, track(uri).tags())
            assertEquals(next, graph.library.indexPublished(uri).tags())
        } finally { sandbox.deleteRecursively() }
    }
}
