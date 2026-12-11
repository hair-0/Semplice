package app.semplice.player.library

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

internal class FolderIndex(private val resolver: ContentResolver) {
    suspend fun name(root: Uri): String {
        val id = DocumentsContract.getTreeDocumentId(root)
        val uri = DocumentsContract.buildDocumentUriUsingTree(root, id)
        val label = try {
            query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME)) { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // A provider may expose the children without useful metadata for the selected root.
        }
        return label?.takeIf(String::isNotBlank) ?: id.substringAfterLast('/').substringAfterLast(':').ifBlank { id }
    }

    suspend fun scan(root: Uri, name: String, onIssue: () -> Unit, emit: suspend (Uri, String) -> Unit) {
        scanTree(root, name, onIssue, { _, _ -> false }) { doc, parent, _ -> emit(doc, parent) }
    }

    suspend fun scanTree(root: Uri, name: String, onIssue: () -> Unit,
        skip: (String, List<String>) -> Boolean, emit: suspend (Uri, String, List<String>) -> Unit) {
        val job = currentCoroutineContext()
        val rootId = DocumentsContract.getTreeDocumentId(root)
        val pending = ArrayDeque<Pair<List<String>, String>>()
        pending.add(listOf(rootId) to name)
        val visited = hashSetOf<String>()
        while (pending.isNotEmpty()) {
            job.ensureActive()
            val (ancestors, path) = pending.removeLast()
            val id = ancestors.last()
            if (!visited.add(id) || skip(path, ancestors)) continue
            val files: List<Entry> = try {
                val directory = DocumentsContract.buildChildDocumentsUriUsingTree(root, id)
                query(directory, columns) { rows ->
                    if (rows.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                        rows.extras.containsKey(DocumentsContract.EXTRA_ERROR)) onIssue()
                    val key = rows.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                    val label = rows.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                    val mime = rows.getColumnIndex(Document.COLUMN_MIME_TYPE)
                    buildList<Entry> {
                        while (rows.moveToNext()) {
                            job.ensureActive()
                            add(Entry(rows.getString(key), if (label < 0) "" else rows.getString(label).orEmpty(),
                                if (mime < 0) "" else rows.getString(mime).orEmpty()))
                        }
                    }
                } ?: throw IOException("Folder contents unavailable")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                job.ensureActive()
                if (id == rootId && e is SecurityException) throw e
                onIssue()
                continue
            }
            for (file in files) {
                job.ensureActive()
                val childId = file.id
                if (childId.isNullOrBlank()) { onIssue(); continue }
                val extension = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val doc = DocumentsContract.buildDocumentUriUsingTree(root, childId)
                val mime = file.mime.ifBlank {
                    if (extension in audioExtensions) "" else try {
                        resolver.getType(doc).orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ""
                    }.also { if (it.isBlank()) onIssue() }
                }
                if (mime == Document.MIME_TYPE_DIR) {
                    pending.add((ancestors + childId) to "$path/${file.name.ifBlank { childId.substringAfterLast('/') }}")
                } else if (mime.startsWith("audio/") || extension in audioExtensions) {
                    emit(doc, path, ancestors)
                }
            }
        }
    }

    private suspend fun <T> query(uri: Uri, columns: Array<String>, read: (android.database.Cursor) -> T): T? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { runCatching { signal.cancel() } }
            if (continuation.isActive) continuation.resumeWith(runCatching {
                resolver.query(uri, columns, null, null, null, signal)?.use(read)
            })
        }

    private data class Entry(val id: String?, val name: String, val mime: String)

    private companion object {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val audioExtensions = setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "opus", "wav", "aif", "aiff", "wma", "ape", "amr", "mka", "webm")
    }
}

internal fun documentKey(uri: Uri): String? = runCatching {
    uri.authority?.let { "$it:${DocumentsContract.getDocumentId(uri)}" }
}.getOrNull()

internal fun treeKey(uri: Uri): Pair<String, String>? = runCatching {
    if (uri.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(uri))
        uri.authority?.let { it to DocumentsContract.getTreeDocumentId(uri) }
    else null
}.getOrNull()
