package app.semplice.player.library

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class FolderIndex(private val resolver: ContentResolver) {
    fun name(root: Uri): String {
        val id = DocumentsContract.getTreeDocumentId(root)
        val uri = DocumentsContract.buildDocumentUriUsingTree(root, id)
        return resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }?.takeIf(String::isNotBlank) ?: id.substringAfterLast('/').substringAfterLast(':').ifBlank { id }
    }

    suspend fun scan(root: Uri, name: String, emit: suspend (Uri, String) -> Unit) {
        val job = currentCoroutineContext()
        val pending = ArrayDeque<Pair<String, String>>()
        pending.add(DocumentsContract.getTreeDocumentId(root) to name)
        val visited = hashSetOf<String>()
        while (pending.isNotEmpty()) {
            job.ensureActive()
            val (id, path) = pending.removeLast()
            if (!visited.add(id)) continue
            val directory = DocumentsContract.buildChildDocumentsUriUsingTree(root, id)
            val files = resolver.query(directory, columns, null, null, null)?.use { rows ->
                buildList<Entry> {
                    while (rows.moveToNext()) {
                        job.ensureActive()
                        add(Entry(rows.getString(0), rows.getString(1).orEmpty(), rows.getString(2).orEmpty()))
                    }
                }
            } ?: throw IOException("Folder contents unavailable")
            for (file in files) {
                job.ensureActive()
                if (file.mime == Document.MIME_TYPE_DIR) {
                    pending.add(file.id to "$path/${file.name}")
                } else if (file.mime.startsWith("audio/") ||
                    file.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in audioExtensions
                ) {
                    emit(DocumentsContract.buildDocumentUriUsingTree(root, file.id), path)
                }
            }
        }
    }

    private data class Entry(val id: String, val name: String, val mime: String)

    private companion object {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val audioExtensions = setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "opus", "wav", "aif", "aiff", "wma", "ape")
    }
}

internal fun documentKey(uri: Uri): String? = runCatching {
    uri.authority?.let { "$it:${DocumentsContract.getDocumentId(uri)}" }
}.getOrNull()
