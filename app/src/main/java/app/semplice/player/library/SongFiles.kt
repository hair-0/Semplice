package app.semplice.player.library

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class SongFiles(private val context: Context, private val library: LibraryRepository) {
    internal data class Consent(val request: PendingIntent, val retry: Boolean)

    suspend fun delete(track: Track): Consent? = withContext(Dispatchers.IO) {
        require(!track.id.startsWith("plugin:"))
        val resolver = context.contentResolver
        val document = library.grantedTreeDocument(track.id) ?: track.documentUri?.let(Uri::parse)
        val original = Uri.parse(track.uri)
        val media = if (original.authority == MediaStore.AUTHORITY) original else
            runCatching { MediaStore.getMediaUri(context, document ?: original) }.getOrNull()
        if (media != null && Build.VERSION.SDK_INT >= 30 && !track.ownedByApp)
            return@withContext Consent(MediaStore.createDeleteRequest(resolver, listOf(media)), false)
        try {
            val deleted = when {
                document != null && DocumentsContract.isDocumentUri(context, document) && media == null ->
                    DocumentsContract.deleteDocument(resolver, document)
                media != null -> resolver.delete(media, null, null) > 0
                DocumentsContract.isDocumentUri(context, original) -> DocumentsContract.deleteDocument(resolver, original)
                else -> false
            }
            check(deleted)
        } catch (e: RecoverableSecurityException) {
            return@withContext Consent(e.userAction.actionIntent, true)
        }
        library.deletedFile(track)
        null
    }

    suspend fun folder(track: Track): Intent = withContext(Dispatchers.IO) {
        val source = Uri.parse(track.documentUri ?: track.uri)
        val file = library.grantedTreeDocument(track.id) ?: if (source.authority == MediaStore.AUTHORITY)
            MediaStore.getDocumentUri(context, source) else source
        requireNotNull(file)
        val id = DocumentsContract.getDocumentId(file)
        // Only ExternalStorageProvider defines path-shaped document IDs.
        val parent = if (file.authority == "com.android.externalstorage.documents") {
            val root = id.substringBefore(':') + ":"
            val parentId = if ('/' in id.substringAfter(':')) id.substringBeforeLast('/') else root
            DocumentsContract.buildDocumentUri(file.authority, parentId)
        } else library.parentDocument(track.id) ?: file
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(parent, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (view.resolveActivity(context.packageManager) != null) view else
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, parent)
    }
}
