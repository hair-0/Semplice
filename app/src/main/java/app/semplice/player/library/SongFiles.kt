package app.semplice.player.library

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class SongFiles(private val context: Context, private val library: LibraryRepository) {
    internal data class Consent(val request: PendingIntent, val retry: Boolean)

    suspend fun delete(track: Track): Consent? = withContext(Dispatchers.IO) {
        require(!track.id.startsWith("plugin:"))
        val current = checkNotNull(library.track(track.id))
        check(current.available && current.uri == track.uri && current.documentUri == track.documentUri)
        val resolver = context.contentResolver
        val original = Uri.parse(track.uri)
        val document = listOfNotNull(library.grantedTreeDocument(track.id), track.documentUri?.let(Uri::parse), original)
            .distinct().firstOrNull { DocumentsContract.isDocumentUri(context, it) && resolver.checkAudioSource(it) == null }
        val media = if (original.authority == MediaStore.AUTHORITY) original else
            runCatching { MediaStore.getMediaUri(context, document ?: original) }.getOrNull()
        val writableDocument = document?.takeIf { uri ->
            val key = treeKey(uri)
            val canWrite = if (key != null) library.folderGrants.music().any { it.isWritePermission && treeKey(it.uri) == key }
                else resolver.persistedUriPermissions.any { it.isWritePermission && it.uri == uri }
            canWrite && runCatching {
                resolver.query(uri, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                    it.moveToFirst() && it.getInt(0) and Document.FLAG_SUPPORTS_DELETE != 0
                } == true
            }.getOrDefault(false)
        }
        if (media != null && writableDocument == null && Build.VERSION.SDK_INT >= 30 && !current.ownedByApp)
            return@withContext Consent(MediaStore.createDeleteRequest(resolver, listOf(media)), false)
        try {
            val deleted = when {
                writableDocument != null -> DocumentsContract.deleteDocument(resolver, writableDocument)
                media != null -> resolver.delete(media, null, null) == 1
                else -> false
            }
            check(deleted)
        } catch (e: RecoverableSecurityException) {
            return@withContext Consent(e.userAction.actionIntent, true)
        }
        // Once the provider has deleted the file, finish cleanup even if the row leaves composition.
        withContext(NonCancellable) { library.deletedFile(current) }
        null
    }

    suspend fun folder(trackId: String): FolderLocation = withContext(Dispatchers.IO) {
        val track = library.track(trackId) ?: return@withContext FolderLocation(null, "", SourceProblem.MISSING)
        require(!track.id.startsWith("plugin:"))
        val tree = library.grantedTreeDocument(track.id)
        context.locateAudio(track, tree, library.sourceDocuments(track.id))
    }

    suspend fun folderRoot(folder: MusicFolder): FolderLocation = withContext(Dispatchers.IO) {
        val tree = Uri.parse(folder.uri)
        val key = treeKey(tree) ?: return@withContext FolderLocation(null, folder.name, SourceProblem.UNAVAILABLE)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, key.second)
        val granted = library.folderGrants.music().any { treeKey(it.uri) == key }
        val problem = when {
            !granted -> SourceProblem.ACCESS
            runCatching { context.contentResolver.getType(root) == Document.MIME_TYPE_DIR }.getOrDefault(false) -> null
            else -> SourceProblem.UNAVAILABLE
        }
        FolderLocation(root, if (key.first == EXTERNAL_STORAGE_DOCUMENTS) key.second.replaceFirst(":", ":/") else folder.name, problem)
    }
}
