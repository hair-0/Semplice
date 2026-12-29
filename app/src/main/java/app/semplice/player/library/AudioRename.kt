package app.semplice.player.library

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import app.semplice.player.MainViewModel
import app.semplice.player.WriteReceipt
import app.semplice.player.WriteRequest
import app.semplice.player.ai.WorkflowAuthorization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class RenameStatus { RENAMED, COLLISION, DENIED, FAILED, LYRICS_FAILED, CHECK_NAME }
private class Collision : Exception()
private class NameUncertain : Exception()

private fun ContentResolver.nameOf(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

private fun ContentResolver.checkMediaName(uri: Uri, change: AudioRename) {
    val path = MediaStore.MediaColumns.RELATIVE_PATH
    val name = MediaStore.MediaColumns.DISPLAY_NAME
    val folder = requireNotNull(query(uri, arrayOf(path, name), null, null, null)?.use {
        check(it.moveToFirst() && it.getString(1) == change.before)
        it.getString(0)
    })
    val files = MediaStore.Files.getContentUri(uri.pathSegments.first())
    checkNotNull(query(files, arrayOf(name), "$path = ?",
        arrayOf(folder), null)).use { rows ->
        while (rows.moveToNext()) if (rows.getString(0).equals(change.after, true)) throw Collision()
    }
}

private data class Sidecar(val source: Uri, val name: String, val target: String)
private fun ContentResolver.checkFolder(document: Uri, change: AudioRename): Sidecar? {
    val id = DocumentsContract.getDocumentId(document)
    val parent = if (document.authority == EXTERNAL_STORAGE_DOCUMENTS) externalParentId(id)
        else DocumentsContract.findDocumentPath(this, document)?.path?.dropLast(1)?.lastOrNull()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(document, requireNotNull(parent))
    var original = false
    var sidecar: Sidecar? = null
    var sharedStem = false
    val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, OpenableColumns.DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE)
    checkNotNull(query(children, projection, null, null, null)).use {
        while (it.moveToNext()) {
            val name = it.getString(1) ?: continue
            if (it.getString(0) == id) {
                check(name == change.before)
                original = true
            } else if (name.equals(change.after, true)) throw Collision()
            else if (change.lyrics) {
                if (name.equals(change.after.lrcName(), true)) throw Collision()
                if (name.equals(change.before.lrcName(), true)) {
                    if (sidecar != null || it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) throw Collision()
                    sidecar = Sidecar(DocumentsContract.buildDocumentUriUsingTree(document, it.getString(0)),
                        name, change.after.substringBeforeLast('.') + "." + name.substringAfterLast('.'))
                } else if ((name.substringBeforeLast('.').equals(change.before.substringBeforeLast('.'), true) ||
                    name.substringBeforeLast('.').equals(change.after.substringBeforeLast('.'), true)) &&
                    it.getString(2)?.startsWith("audio/") == true) sharedStem = true
            }
        }
        check(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
        check(!it.extras.containsKey(DocumentsContract.EXTRA_ERROR))
    }
    check(original)
    if (sharedStem && sidecar != null) throw Collision()
    return sidecar
}

/** Never run an audio tag edit a second time to repair a filename or a sidecar. */
internal suspend fun MainViewModel.renameAudio(
    source: Track, change: AudioRename, receipt: WriteReceipt, authorize: WorkflowAuthorization,
): RenameStatus = withContext(Dispatchers.IO) {
    val resolver = applicationContext.contentResolver
    val original = source.uri.toUri()
    val media = original.authority == MediaStore.AUTHORITY
    var moved = false
    try {
        check(change.before != change.after && change.after.substringAfterLast('.') == change.before.substringAfterLast('.'))
        check(audioName(change.before, TrackTags("", "", ""), NamePattern.CUSTOM,
            change.after) == change.after)
        val live = requireNotNull(library.track(source.id))
        check(live.uri == source.uri && live.available)
        check(fileTags.sameFile(live, receipt.target))
        var tree = library.grantedTreeDocument(live.id)?.takeIf { candidate ->
            library.folderGrants.music().any { it.isWritePermission && treeKey(it.uri) == treeKey(candidate) }
        }
        // A grant for one document does not necessarily survive a change to its document ID.
        val needsDirectory = !media || !live.ownedByApp && live.documentUri != null
        if ((change.lyrics || needsDirectory) && tree == null) {
            tree = authorize(WriteRequest.ChooseDocument(live, directoryOnly = true))?.uri
                ?: return@withContext RenameStatus.DENIED
        }
        val doc = tree
        if (doc != null) check(fileTags.sameFile(live, doc))
        suspend fun perform(): RenameStatus = fileTags.exclusive {
            var sidecar: Sidecar? = null
            check(resolver.nameOf(original) == change.before && !fileTags.info(live).recovery)
            val hash = requireNotNull(receipt.hash)
            check(fileTags.digest(original) == hash)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val next = library.renameSource(live, doc) {
                    sidecar = doc?.let { resolver.checkFolder(it, change) }
                    if (media) resolver.checkMediaName(original, change)
                    check(resolver.nameOf(original) == change.before)
                    val target = if (media) {
                        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, change.after) }
                        check(resolver.update(original, values, null, null) == 1)
                        original
                    } else requireNotNull(DocumentsContract.renameDocument(resolver, requireNotNull(doc), change.after))
                    moved = true
                    if (fileTags.digest(target) != hash) throw NameUncertain()
                    target
                }
                if (resolver.nameOf(next.uri.toUri()) != change.after) throw NameUncertain()
                sidecar?.let { lyric -> try {
                    check(resolver.nameOf(lyric.source) == lyric.name)
                    val hashBefore = fileTags.digest(lyric.source)
                    val after = requireNotNull(DocumentsContract.renameDocument(resolver, lyric.source, lyric.target))
                    check(resolver.nameOf(after) == lyric.target && fileTags.digest(after) == hashBefore)
                } catch (_: Exception) { return@withContext RenameStatus.LYRICS_FAILED } }
                RenameStatus.RENAMED
            }
        }
        try { perform() } catch (denied: SecurityException) {
            // Do not hold either the library or writer mutex across a system prompt.
            if (!media || moved || resolver.nameOf(original) != change.before) throw denied
            val sender = if (Build.VERSION.SDK_INT >= 30)
                MediaStore.createWriteRequest(resolver, listOf(original)).intentSender
            else (denied as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender ?: throw denied
            if (authorize(WriteRequest.Consent(sender, original))?.uri != original) RenameStatus.DENIED
            else perform()
        }
    } catch (cancel: CancellationException) { throw cancel }
    catch (_: Collision) { RenameStatus.COLLISION }
    catch (_: Exception) {
        when {
            moved -> RenameStatus.CHECK_NAME
            runCatching { resolver.nameOf(original) == change.before }.getOrDefault(false) -> RenameStatus.FAILED
            else -> RenameStatus.CHECK_NAME
        }
    }
}
