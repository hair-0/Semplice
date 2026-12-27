package app.semplice.player.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MIB = 1024L * 1024L
internal const val LIBRARY_LIMIT = 4L * 1024 * MIB
internal const val SONG_LIMIT = 100_000
internal const val ENTRY_LIMIT = 400_000
private const val SPACE_RESERVE = 16 * MIB

internal class ArchiveSpaceException : IOException("space")
internal class ArchiveSizeException : IOException("size")

internal enum class ArchivePhase { PREPARE, EXPORT, CHECK, MATCH, RESTORE, FINISH }
internal data class ArchiveProgress(val phase: ArchivePhase, val done: Int = 0, val total: Int = 0)

internal fun File.requireArchiveSpace(expected: Long = 0) {
    if (usableSpace < expected + SPACE_RESERVE) throw ArchiveSpaceException()
}

internal fun archiveLimit(name: String): Long = when {
    name == "settings.zip" -> 260 * MIB
    name == "library.json" -> 32 * MIB
    name in setOf("songs.jsonl", "listening.jsonl", "usage.jsonl") || name.startsWith("queue-") -> 256 * MIB
    name.startsWith("credit-") -> 8192
    name.startsWith("cover-") || name.startsWith("source-") || name.startsWith("artist-") ||
        name.startsWith("playlist-") -> 6 * MIB
    else -> 12 * MIB
}

/** Validate as we write so that the file picker never receives an archive we cannot read. */
internal class LibraryZip(
    output: OutputStream,
    private val cache: File,
    private val owner: CoroutineContext,
) : ZipOutputStream(output) {
    private var total = 0L
    private var count = 0
    private var remaining = 0L
    private var nextCheck = 0L

    override fun putNextEntry(e: ZipEntry) {
        if (++count > ENTRY_LIMIT) throw ArchiveSizeException()
        remaining = archiveLimit(e.name)
        super.putNextEntry(e)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        owner.ensureActive()
        if (len > remaining || len > LIBRARY_LIMIT - total) throw ArchiveSizeException()
        if (total >= nextCheck) {
            cache.requireArchiveSpace()
            nextCheck = total + 4 * MIB
        }
        super.write(b, off, len)
        remaining -= len
        total += len
    }
}

internal fun InputStream.copyChecked(
    output: OutputStream,
    limit: Long,
    caller: CoroutineContext? = null,
    cache: File? = null,
): Long {
    val buffer = ByteArray(65_536)
    var size = 0L
    var nextCheck = 0L
    while (true) {
        caller?.ensureActive()
        val read = read(buffer)
        if (read < 0) return size
        if (read == 0) throw IOException("empty read")
        if (read > limit - size) throw ArchiveSizeException()
        if (cache != null && size >= nextCheck) {
            cache.requireArchiveSpace()
            nextCheck = size + 4 * MIB
        }
        size += read
        output.write(buffer, 0, read)
    }
}
