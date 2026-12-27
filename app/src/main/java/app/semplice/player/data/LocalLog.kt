package app.semplice.player.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class LogEntry(val time: String, val module: String, val code: String) {
    fun line() = "$time $module $code"
}

internal data class LogSnapshot(val entries: List<LogEntry>, val incomplete: Boolean)

internal class LocalLog(private val folder: File) {
    constructor(context: Context) : this(File(context.filesDir, "diagnostics"))

    private fun part(index: Int) = File(folder, "events-$index.log")

    suspend fun event(module: String, code: String) = withContext(Dispatchers.IO) {
        // Only application-defined event names may be recorded.
        if (!module.matches(token) || !code.matches(token)) return@withContext
        lock.withLock {
            // Diagnostic storage failures must not interrupt playback or imports.
            try {
                if (!folder.isDirectory && !folder.mkdirs()) return@withLock
                val line = LogEntry(Instant.now().toString(), module, code).line() + "\n"
                val active = part(0)
                if (active.exists() && !active.isFile) return@withLock
                if (active.length() + line.length > PART_BYTES) {
                    if (part(1).exists() && !part(1).isFile) return@withLock
                    if (!discard(part(2))) return@withLock
                    if (part(1).exists() && !part(1).renameTo(part(2))) return@withLock
                    if (!active.renameTo(part(1))) return@withLock
                }
                active.appendText(line)
            } catch (_: IOException) {
                // Logging is best effort.
            } catch (_: SecurityException) {
                // Storage can become unavailable while a service is running.
            }
        }
    }

    /** Old versions could keep appending if a rotation failed. Read a bounded tail. */
    suspend fun read(): LogSnapshot = withContext(Dispatchers.IO) {
        lock.withLock {
            var incomplete = false
            val rows = buildList {
                for (index in 2 downTo 0) {
                    val source = part(index)
                    if (!source.exists()) continue
                    val bytes = RandomAccessFile(source, "r").use { file ->
                        val length = file.length()
                        // Older versions rotated after appending the final line.
                        val count = minOf(length, PART_BYTES + 256L).toInt()
                        if (count < length) incomplete = true
                        file.seek(length - count)
                        ByteArray(count).also(file::readFully)
                    }
                    for (line in bytes.decodeToString().lineSequence()) {
                        if (line.isEmpty()) continue
                        val match = entry.matchEntire(line)
                        if (match == null) {
                            incomplete = true
                            continue
                        }
                        val (time, module, code) = match.destructured
                        add(LogEntry(time, module, code))
                    }
                }
            }
            LogSnapshot(rows, incomplete)
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            var failed = false
            for (index in 0..2) if (!discard(part(index))) failed = true
            if (failed) throw IOException("Could not clear local diagnostics")
        }
    }

    private fun discard(file: File) = !file.exists() || (file.isFile && file.delete())

    private companion object {
        const val PART_BYTES = 256 * 1024
        val lock = Mutex()
        val token = Regex("[A-Za-z0-9_]{1,80}")
        val entry = Regex("""(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z) ($token) ($token)""")
    }
}
