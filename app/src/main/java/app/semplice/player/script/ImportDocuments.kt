package app.semplice.player.script

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal class DocumentReadTimeout : IOException()

/**
 * Some cloud providers ignore cancellation or block in a pipe. A normal withContext(IO)
 * cannot finish until the blocking call returns. Bound unfinished reads across imports,
 * resume only an active caller, and never queue more work behind a stalled provider.
 */
internal class DocumentReads(limit: Int) {
    private val available = Semaphore(limit)
    private val io = Dispatchers.IO.asExecutor()

    suspend fun <T : Any> await(timeoutMs: Long, cancel: () -> Unit, read: () -> T): T =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { caller ->
                if (!available.tryAcquire()) throw DocumentReadTimeout()
                caller.invokeOnCancellation { io.execute { runCatching(cancel) } }
                io.execute {
                    val result = try {
                        if (!caller.isActive) return@execute
                        runCatching(read)
                    } finally {
                        available.release()
                    }
                    if (caller.isActive) caller.resumeWith(result)
                }
            }
        } ?: throw DocumentReadTimeout()
}

// An optional name lookup must never consume a slot required for reading a package.
private val names = DocumentReads(2)
private val packages = DocumentReads(3)

internal suspend fun ContentResolver.importLabel(uri: Uri): String {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return ""
    val signal = CancellationSignal()
    return try {
        names.await(2_500, signal::cancel) {
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
            query(uri, columns, null, null, null, signal)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) importFileName(cursor.getString(index)) else ""
            }.orEmpty()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        "" // A display name is optional. Opening the document may still work.
    }
}

internal suspend fun ContentResolver.importBytes(uri: Uri, inferType: Boolean): ByteArray {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "uri" }
    val signal = CancellationSignal()
    val current = AtomicReference<InputStream?>()
    return packages.await(45_000, cancel = {
        try { signal.cancel() } finally { current.getAndSet(null)?.close() }
    }) {
        if (inferType) require(getType(uri)?.lowercase() in PLUGIN_FILE_TYPES) { "uri" }
        signal.throwIfCanceled()
        requireNotNull(openAssetFileDescriptor(uri, "r", signal)) { "uri" }.use { asset ->
            require(asset.declaredLength <= MAX_PACKAGE_BYTES) { "size" }
            asset.createInputStream().use { stream ->
                current.set(stream)
                try {
                    signal.throwIfCanceled()
                    stream.bounded(MAX_PACKAGE_BYTES)
                } finally {
                    current.set(null)
                }
            }
        }
    }
}
