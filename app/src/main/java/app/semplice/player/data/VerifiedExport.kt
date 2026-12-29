package app.semplice.player.data

import android.content.Context
import android.net.Uri
import app.semplice.player.R
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A provider can close the output pipe successfully without storing all of its bytes. */
internal class ExportCheckException(val messageId: Int, cause: Throwable? = null) : IOException(cause)

internal fun InputStream.matchesExport(size: Long, expected: ByteArray): Boolean {
    if (size < 0) return false
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var remaining = size
    while (remaining > 0) {
        val count = read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (count <= 0) return false
        digest.update(buffer, 0, count)
        remaining -= count
    }
    return read() == -1 && digest.digest().contentEquals(expected)
}

// Only for user-selected CreateDocument destinations or private export staging files.
// Never delete the destination or repeat a write after opening an output stream.
internal suspend fun Context.publishExport(uri: Uri, staged: File) {
    val size = staged.length()
    currentCoroutineContext().ensureActive()
    withContext(Dispatchers.IO + NonCancellable) {
        val resolver = contentResolver
        val digest = MessageDigest.getInstance("SHA-256")
        val output = try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: IllegalArgumentException) {
            // Some streaming providers only accept "w" on a newly created document.
            resolver.openOutputStream(uri, "w")
        } ?: throw IOException("Export destination unavailable")
        DigestOutputStream(output, digest).use { sink ->
            if (staged.inputStream().use { it.copyTo(sink, 64 * 1024) } != size)
                throw IOException("Export source changed")
        }
        val checksum = digest.digest()
        var mismatch = false
        var failure: Exception? = null
        // Give providers with an asynchronous close callback a chance to publish.
        for (wait in listOf(0L, 120L, 450L)) {
            delay(wait)
            try {
                val incoming = resolver.openInputStream(uri) ?: continue
                if (incoming.use { it.matchesExport(size, checksum) }) return@withContext
                mismatch = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                if (e is SecurityException) break
            }
        }
        throw ExportCheckException(if (mismatch) R.string.export_mismatch else R.string.export_unconfirmed, failure)
    }
}

internal suspend fun Context.stageExport(uri: Uri, limit: Long = Long.MAX_VALUE, build: suspend (OutputStream) -> Unit) =
    withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("export-", ".tmp", cacheDir)
        try {
            temporary.outputStream().buffered().use { build(it) }
            if (temporary.length() > limit) throw ArchiveSizeException()
            publishExport(uri, temporary)
        } finally {
            temporary.delete()
        }
    }
