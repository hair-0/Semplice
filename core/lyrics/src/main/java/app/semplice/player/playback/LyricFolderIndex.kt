package app.semplice.player.playback

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.LruCache
import java.io.IOException
import java.util.TreeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val FOLDER_BUDGET = 2 * 1024 * 1024
private const val EXTERNAL_DOCUMENTS = "com.android.externalstorage.documents"

/**
 * Read-only snapshot for one scan. Only Android's external storage provider gives document
 * IDs with filesystem semantics. Edits, history and normal playback always re-query directly.
 */
internal class LyricFolderIndex(private val resolver: ContentResolver) {
    private class Folder(var weight: Int) {
        val lyrics = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
    }

    private val folders = object : LruCache<Uri, Folder>(FOLDER_BUDGET) {
        override fun sizeOf(key: Uri, value: Folder) = value.weight
    }

    suspend fun find(doc: Uri, allowed: () -> Boolean, fallback: (Uri) -> Uri?): Uri? {
        if (!allowed()) throw CancellationException()
        if (doc.authority != EXTERNAL_DOCUMENTS || !DocumentsContract.isTreeUri(doc)) return fallback(doc)
        val id = DocumentsContract.getDocumentId(doc)
        val root = DocumentsContract.getTreeDocumentId(doc)
        val parent = id.substringBeforeLast('/', id.substringBefore(':') + ":")
        if (parent != root && !parent.startsWith(if (root.endsWith(':')) root else "$root/")) return null
        val directory = DocumentsContract.buildChildDocumentsUriUsingTree(doc, parent)
        val target = id.removePrefix(parent).removePrefix("/").substringBeforeLast('.') + ".lrc"
        val folder = folders.get(directory) ?: readFolder(directory, allowed)?.also {
            folders.put(directory, it)
        } ?: return fallback(doc)
        val match = folder.lyrics[target]?.takeUnless { it == id } ?: return null
        return DocumentsContract.buildDocumentUriUsingTree(doc, match)
    }

    private suspend fun readFolder(directory: Uri, allowed: () -> Boolean): Folder? {
        val folder = Folder(512 + 2 * directory.toString().length)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(directory, columns, null, null, null) ?: throw IOException("Cannot list lyrics")
        val context = currentCoroutineContext()
        cursor.use {
            while (it.moveToNext()) {
                if (it.position % 64 == 0) {
                    context.ensureActive()
                    if (!allowed()) throw CancellationException()
                }
                val name = it.getString(1) ?: continue
                if (!name.endsWith(".lrc", ignoreCase = true) || it.getString(2) == Document.MIME_TYPE_DIR) continue
                val id = it.getString(0) ?: continue
                // Never treat a partial listing as complete. Fall back to the uncached single lookup.
                folder.weight += 192 + 2 * (name.length + id.length)
                if (folder.weight > FOLDER_BUDGET) return null
                folder.lyrics.putIfAbsent(name, id)
            }
            if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) throw IOException("Listing incomplete")
        }
        return folder
    }
}
