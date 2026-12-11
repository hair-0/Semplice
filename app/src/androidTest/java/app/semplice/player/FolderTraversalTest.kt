package app.semplice.player

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.library.FolderIndex
import app.semplice.player.library.ScanRules
import app.semplice.player.data.ScanExclusion
import app.semplice.player.library.treeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FolderTraversalTest {
    private val root = Uri.parse("content://semplice.fixture/tree/root")

    @Test fun anUnreadableSubdirectoryAndMalformedRowDoNotStopOtherAudio() = runBlocking(Dispatchers.IO) {
        val content = FolderIndex(ContentResolver.wrap(FakeFolders()))
        val results = mutableListOf<Pair<String, String>>()
        var failures = 0
        content.scan(root, "Music", { failures++ }) { doc, folder ->
            results.add(DocumentsContract.getDocumentId(doc) to folder)
        }
        assertEquals(listOf("top" to "Music", "child" to "Music/Nested"), results)
        assertEquals(2, failures)
        assertEquals(treeKey(root), treeKey(Uri.parse("content://semplice.fixture/tree/%72oot")))
    }

    @Test fun excludedSubtreesAreNeverQueriedAndAllowedChildrenKeepTheirLineage() = runBlocking(Dispatchers.IO) {
        val provider = FakeFolders()
        val resolver = ContentResolver.wrap(provider)
        val rules = ScanRules(listOf(ScanExclusion("content://semplice.fixture/tree/bad", "Locked")), resolver)
        val seen = mutableListOf<List<String>>()
        FolderIndex(resolver).scanTree(root, "Music", onIssue = {}, skip = { path, lineage ->
            rules.blocks(path, root.authority, lineage)
        }) { _, _, ancestors -> seen.add(ancestors) }
        assertEquals(listOf(listOf("root"), listOf("root", "nested")), seen)
        assertTrue("bad" !in provider.queried)
    }

    @Test fun providersMayDeliverValidRowsWhileTheFolderIsStillLoading() = runBlocking(Dispatchers.IO) {
        val index = FolderIndex(ContentResolver.wrap(FakeFolders(incomplete = true)))
        val seen = mutableListOf<Uri>()
        var incomplete = 0
        index.scan(root, "Music", { incomplete++ }) { doc, _ -> seen.add(doc) }
        assertTrue(seen.isNotEmpty())
        assertTrue(incomplete >= 3)
    }

    @Test fun lostRootGrantAndCancellationAreNotReportedAsSkippedChildren() = runBlocking(Dispatchers.IO) {
        val failed = FolderIndex(ContentResolver.wrap(FakeFolders(inaccessibleRoot = true)))
        val unavailable = runCatching { failed.scan(root, "Music", { error("Root is not a child") }) { _, _ -> } }
        assertTrue(unavailable.exceptionOrNull() is SecurityException)
        val content = FolderIndex(ContentResolver.wrap(FakeFolders()))
        var start = 0
        val cancelled = runCatching {
            content.scan(root, "Music", {}) { _, _ -> start++; throw CancellationException("test") }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals(1, start)
    }
}

private class FakeFolders(private val inaccessibleRoot: Boolean = false, private val incomplete: Boolean = false) : ContentProvider() {
    val queried = mutableListOf<String>()
    override fun onCreate() = true
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?): Cursor {
        val id = DocumentsContract.getDocumentId(uri)
        queried.add(id)
        if (id == "bad" || (id == "root" && inaccessibleRoot)) throw SecurityException("Temporary provider failure")
        return MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)).apply {
            if (incomplete && id == "root") extras = android.os.Bundle().apply { putBoolean(android.provider.DocumentsContract.EXTRA_LOADING, true) }
            when (id) {
                "root" -> {
                    addRow(arrayOf("nested", "Nested", Document.MIME_TYPE_DIR))
                    addRow(arrayOf("bad", "Temporarily locked", Document.MIME_TYPE_DIR))
                    addRow(arrayOf("top", "TOP.MP3", "application/octet-stream"))
                    addRow(arrayOf(null, "Broken.mp3", "audio/mpeg"))
                }
                "nested" -> {
                    addRow(arrayOf("child", "Song", "audio/flac"))
                    addRow(arrayOf("root", "Loop", Document.MIME_TYPE_DIR))
                    addRow(arrayOf("notes", "notes.txt", "text/plain"))
                }
            }
        }
    }
}
