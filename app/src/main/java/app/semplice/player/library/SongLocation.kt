package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.util.Locale

data class FolderCount(val folderUri: String, val count: Int)
data class RemovedSong(val id: String, val title: String, val artist: String, val folder: String)
internal class WrongAudio : IllegalArgumentException()
internal data class RestoreState(val busy: Boolean = false, val failures: Map<String, SourceProblem> = emptyMap())

internal enum class SourceProblem { MISSING, ACCESS, UNAVAILABLE, EXCLUDED, NO_DIRECTORY, NO_MANAGER }
internal const val EXTERNAL_STORAGE_DOCUMENTS = "com.android.externalstorage.documents"

// Only ExternalStorageProvider uses volume:path document IDs. Other providers may
// use opaque tokens (including slashes), for which we must keep the scanned lineage.
internal fun externalParentId(documentId: String): String? {
    val volume = documentId.substringBefore(':', "")
    val path = documentId.substringAfter(':', "")
    if (volume.isBlank() || '/' in volume || path.isBlank() || !validSegments(path)) return null
    return volume + ":" + path.substringBeforeLast('/', "")
}

private fun validSegments(path: String) = path.split('/').none { it.isBlank() || it == "." || it == ".." }

// Android's Documents shortcut aliases the primary volume's Documents folder.
// Keep the provider-issued IDs for persisted grants and track keys.
internal fun externalStorageId(raw: String): String? {
    val volume = raw.substringBefore(':', "")
    val path = raw.substringAfter(':', "")
    if (volume.isBlank() || '/' in volume || '\\' in raw || '\u0000' in raw ||
        (path.isNotEmpty() && !validSegments(path))) return null
    if (volume != "home") return raw
    return if (path.isEmpty()) "primary:Documents" else "primary:Documents/$path"
}

/** Validate the whole path, then express it in the granted tree's own namespace. */
internal fun externalTreeChildId(root: String, child: String): String? {
    val parent = externalStorageId(root) ?: return null
    val target = externalStorageId(child) ?: return null
    val prefix = if (parent.substringAfter(':').isEmpty()) parent else "$parent/"
    if (target.length <= prefix.length || !target.startsWith(prefix)) return null
    val suffix = target.substring(prefix.length)
    return if (root.substringAfter(':').isEmpty()) root + suffix else "$root/$suffix"
}

internal fun mediaParentId(volume: String?, relativePath: String?, mounted: List<String>): String? {
    val path = relativePath?.trimEnd('/') ?: return null
    if (path.isNotEmpty() && !validSegments(path)) return null
    val id = when {
        volume == MediaStore.VOLUME_EXTERNAL_PRIMARY -> "primary"
        volume.isNullOrBlank() || volume == MediaStore.VOLUME_EXTERNAL -> return null
        else -> mounted.firstOrNull { it.equals(volume, true) }
            ?: volume.takeIf { it.matches(Regex("[0-9a-fA-F]{4}-[0-9a-fA-F]{4}")) }?.uppercase(Locale.ROOT)
            ?: return null
    }
    return "$id:$path"
}

internal data class FolderLocation(
    val directory: Uri?,
    val path: String,
    val problem: SourceProblem? = null,
    val initial: Uri? = directory,
) {
    /** The tree document carries our grant. A single-file grant never covers its parent. */
    fun viewIntents(): List<Intent> {
        val parent = directory ?: return emptyList()
        return listOf(Document.MIME_TYPE_DIR, "inode/directory").map { mime ->
            Intent(Intent.ACTION_VIEW).setDataAndType(parent, mime).apply {
                if (DocumentsContract.isTreeUri(parent)) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    // Navigation only. Selecting a file here must not import it or change library grants.
    fun pickerIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        .addCategory(Intent.CATEGORY_OPENABLE).apply {
            initial?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
}

internal fun ContentResolver.checkAudioSource(uri: Uri): SourceProblem? = try {
    if (openAssetFileDescriptor(uri, "r")?.use { true } == true) null else SourceProblem.UNAVAILABLE
} catch (_: SecurityException) {
    SourceProblem.ACCESS
} catch (_: FileNotFoundException) {
    SourceProblem.MISSING
} catch (_: Exception) {
    SourceProblem.UNAVAILABLE
}

internal fun treeParentUri(file: Uri, lineage: List<String>): Uri? {
    val tree = treeKey(file) ?: return null
    val target = documentId(file) ?: return null
    if (lineage.firstOrNull() != tree.second) return null
    val parent = lineage.lastOrNull()?.takeIf { it.isNotBlank() && it != target } ?: return null
    return DocumentsContract.buildDocumentUriUsingTree(file, parent)
}

private fun Context.mediaParent(uri: Uri): Uri? = runCatching {
    val volume = MediaStore.MediaColumns.VOLUME_NAME
    val relative = MediaStore.MediaColumns.RELATIVE_PATH
    contentResolver.query(uri, arrayOf(volume, relative), null, null, null)?.use { rows ->
        if (!rows.moveToFirst()) return@use null
        val storage = getSystemService(StorageManager::class.java)
        val mounted = storage?.storageVolumes.orEmpty().mapNotNull { it.uuid }
        val id = mediaParentId(rows.getString(0), rows.getString(1), mounted) ?: return@use null
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_DOCUMENTS, id)
    }
}.getOrNull()

internal fun Context.locateAudio(track: Track, tree: Uri?, refs: List<FolderAudio>): FolderLocation {
    val original = Uri.parse(track.uri)
    val direct = track.documentUri?.let(Uri::parse)
    val resolver = contentResolver
    val grants = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapNotNullTo(hashSetOf()) { treeKey(it.uri) }
    val candidates = buildSet<Uri> {
        tree?.let(::add)
        refs.forEach { ref ->
            val uri = Uri.parse(ref.documentUri)
            if (treeKey(uri) in grants) add(uri)
        }
        add(original)
        direct?.let(::add)
    }
    var noDirectory: FolderLocation? = null
    var failure: SourceProblem? = null
    for (uri in candidates) {
        val problem = resolver.checkAudioSource(uri)
        if (problem != null) {
            if (failure == null) failure = problem
            continue
        }
        val result = locateAudioSource(track, uri, treeKey(uri) in grants, refs, null)
        if (result.directory != null) return result
        if (noDirectory == null) noDirectory = result
    }
    return noDirectory ?: locateAudioSource(track, original, false, refs, failure ?: SourceProblem.UNAVAILABLE)
}

private fun Context.locateAudioSource(track: Track, source: Uri, grantedTree: Boolean,
    refs: List<FolderAudio>, failure: SourceProblem?): FolderLocation {
    val resolver = contentResolver
    val media = if (source.authority == MediaStore.AUTHORITY) source else
        runCatching { MediaStore.getMediaUri(this, source) }.getOrNull()
    val file = if (source.authority == MediaStore.AUTHORITY)
        runCatching { MediaStore.getDocumentUri(this, source) }.getOrNull() else source

    val treeParent = file?.takeIf { grantedTree }?.let { child ->
        val ref = refs.firstOrNull { treeKey(Uri.parse(it.folderUri)) == treeKey(child) &&
            it.documentKey == documentKey(child) }
        val live = runCatching { DocumentsContract.findDocumentPath(resolver, child)?.path }.getOrNull()
        live?.takeIf { it.lastOrNull() == documentId(child) }?.let { treeParentUri(child, it.dropLast(1)) }
            ?: ref?.let { treeParentUri(child, ancestorIds(it.ancestorIds)) }
    }
    val external = file?.takeIf { it.authority == EXTERNAL_STORAGE_DOCUMENTS }?.let { doc ->
        val id = documentId(doc)?.let(::externalParentId) ?: return@let null
        val root = treeKey(doc)?.second
        if (grantedTree && root != null &&
            (id == root || id.startsWith(if (root.endsWith(':')) root else "$root/")))
            DocumentsContract.buildDocumentUriUsingTree(doc, id)
        else DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_DOCUMENTS, id)
    }
    val parent = treeParent ?: external ?: media?.let { mediaParent(it) }
    val path = parent?.takeIf { it.authority == EXTERNAL_STORAGE_DOCUMENTS }?.let(::documentId)
        ?.replaceFirst(":", ":/") ?: track.folder
    val name = runCatching {
        resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: file?.takeIf { it.authority == EXTERNAL_STORAGE_DOCUMENTS }
        ?.let(::documentId)?.substringAfter(':')?.substringAfterLast('/')
    val label = if (path.isBlank()) source.toString() else listOfNotNull(path.trimEnd('/'), name).joinToString("/")
    val problem = when {
        failure != null -> failure
        parent == null -> SourceProblem.NO_DIRECTORY
        else -> null
    }
    return FolderLocation(parent, label, problem, parent ?: file ?: source)
}
