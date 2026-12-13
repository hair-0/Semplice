package app.semplice.player

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongFileAccessTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun opaqueDocumentIdsUseTheAuthorizedTreeAndDoNotTransferSingleFileGrants() {
        val tree = Uri.parse("content://test.provider/tree/root")
        val file = DocumentsContract.buildDocumentUriUsingTree(tree, "item/opaque")
        val parent = requireNotNull(treeParentUri(file, listOf("root", "actual/parent")))
        assertEquals("actual/parent", DocumentsContract.getDocumentId(parent))
        assertEquals("root", DocumentsContract.getTreeDocumentId(parent))
        assertNull(treeParentUri(file, listOf("other", "wrong")))
        val location = FolderLocation(parent, "folder")
        val intents = location.viewIntents()
        assertEquals(Intent.ACTION_VIEW, intents.first().action)
        assertEquals(DocumentsContract.Document.MIME_TYPE_DIR, intents.first().type)
        assertTrue(intents.all { it.flags == Intent.FLAG_GRANT_READ_URI_PERMISSION })
        val direct = DocumentsContract.buildDocumentUri("test.provider", "id")
        assertTrue(FolderLocation(direct, "folder").viewIntents().all { it.flags == 0 })
        assertTrue(FolderLocation(null, "", initial = file).viewIntents().isEmpty())
    }

    @Test fun restoringMultipleSongsKeepsTheMissingOneAndDoesNotDeleteAnyAudio() = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        val library = LibraryRepository(context, db)
        val resolver = context.contentResolver
        val media = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = requireNotNull(resolver.insert(media, ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "restore-${UUID.randomUUID()}.m4a")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Semplice-QA/")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output ->
                instrumentation.context.assets.open("audio/qa.m4a").use { it.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            val one = library.indexPublished(uri)
            val missing = one.copy(id = "missing", uri = "content://unavailable/document/lost", ownedByApp = false)
            db.library().upsertTracks(listOf(missing))
            val files = SongFiles(context, library)
            val location = files.folder(one.id)
            assertNull(location.problem)
            assertEquals("primary:Music/Semplice-QA", DocumentsContract.getDocumentId(requireNotNull(location.directory)))
            library.hideTrack(one)
            library.hideTrack(missing)
            library.refreshNow()
            assertEquals(2, library.removedCount.first())
            assertEquals(2, library.removedSongs(one.title).first().size)
            assertTrue(runCatching { files.delete(one) }.isFailure)
            val errors = library.restoreHidden(setOf(one.id, missing.id))
            assertEquals(mapOf(missing.id to SourceProblem.ACCESS), errors)
            assertTrue(requireNotNull(library.track(one.id)).available)
            assertEquals(missing.id, library.hiddenSongs.first().single().id)
            assertNotNull(resolver.openFileDescriptor(uri, "r")?.use { it.statSize })
        } finally {
            resolver.delete(uri, null, null)
            db.close()
        }
    }
}
