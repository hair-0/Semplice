package app.semplice.player.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class BackupUnavailable(cause: Throwable? = null) : IOException("Original backup unavailable", cause)

/** A new document per write. A backup only counts after the provider returns all the original bytes. */
internal class OriginalBackups(context: Context) {
    private val resolver = context.contentResolver
    private val grants = FolderGrants(context)
    private val gate = Mutex()
    private val folder = MutableStateFlow(grants.backup)
    val selected = folder.asStateFlow()

    suspend fun choose(tree: Uri?) = withContext(Dispatchers.IO) {
        gate.withLock {
            grants.selectBackup(tree) { candidate ->
                val columns = arrayOf(DocumentsContract.Document.COLUMN_FLAGS)
                val writable = resolver.query(parent(candidate), columns, null, null, null)?.use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0
                }
                if (writable != true) throw BackupUnavailable()
            }
            folder.value = tree
        }
    }

    private fun parent(tree: Uri) = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun label(source: Uri) = runCatching {
        resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    suspend fun audio(target: Uri, original: File, hash: String) {
        create(target, "original." + original.extension, original.length(), hash) { original.inputStream() }
    }

    suspend fun sidecar(target: Uri, original: ByteArray) {
        val hash = MessageDigest.getInstance("SHA-256").digest(original).toHexString()
        create(target, "original.lrc", original.size.toLong(), hash) { original.inputStream() }
    }

    private suspend fun create(target: Uri, fallback: String, size: Long, hash: String, source: () -> InputStream) = gate.withLock {
        val tree = grants.backup ?: throw BackupUnavailable()
        val context = currentCoroutineContext()
        context.ensureActive()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val name = backupName(label(target) ?: fallback, stamp, UUID.randomUUID().toString().take(12))
        var unverified: Uri? = null
        try {
            val destination = DocumentsContract.createDocument(resolver, parent(tree), "application/octet-stream", name)
                ?: throw BackupUnavailable()
            check(destination != target && destination.authority == tree.authority)
            if (destination.authority == target.authority && DocumentsContract.isTreeUri(target))
                check(DocumentsContract.getDocumentId(destination) != DocumentsContract.getDocumentId(target))
            // Only write or clean up a new document. Never truncate a document returned by mistake.
            check(label(destination)?.startsWith(name) == true)
            check(resolver.openInputStream(destination)?.use { it.read() == -1 } == true)
            unverified = destination
            val output = resolver.openOutputStream(destination, "wt") ?: throw BackupUnavailable()
            output.use { out ->
                source().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        context.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        check(n > 0 && total + n <= size)
                        out.write(buffer, 0, n)
                        total += n
                    }
                    check(total == size)
                }
            }
            check(resolver.openInputStream(destination)?.use { verifyBackup(it, size, hash) } == true)
            unverified = null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            throw BackupUnavailable(e)
        } finally {
            unverified?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
        }
    }
}

internal fun backupName(original: String, time: String, nonce: String): String {
    val safe = original.filter { it.isLetterOrDigit() || it in " ._()-" }.trim(' ', '.').takeLast(55)
    return "$time-$nonce-${safe.ifEmpty { "original" }}.bak"
}

internal suspend fun verifyBackup(input: InputStream, expectedLength: Long, expectedHash: String): Boolean {
    val checksum = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var length = 0L
    val context = currentCoroutineContext()
    while (true) {
        context.ensureActive()
        val count = input.read(buffer)
        if (count == -1) break
        if (count <= 0 || length + count > expectedLength) return false
        checksum.update(buffer, 0, count)
        length += count
    }
    return length == expectedLength && checksum.digest().toHexString() == expectedHash
}
