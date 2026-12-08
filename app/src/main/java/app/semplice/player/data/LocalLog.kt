package app.semplice.player.data

import android.content.Context
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LocalLog(context: Context) {
    private val folder = File(context.filesDir, "diagnostics")
    private fun part(index: Int) = File(folder, "events-" + index + ".log")

    suspend fun event(module: String, code: String) = withContext(Dispatchers.IO) {
        // Only application-defined event names may be recorded.
        if (!module.matches(token) || !code.matches(token)) return@withContext
        lock.withLock {
            runCatching {
                folder.mkdirs()
                if (part(0).length() >= 256 * 1024) {
                    part(2).delete()
                    if (part(1).exists()) part(1).renameTo(part(2))
                    part(0).renameTo(part(1))
                }
                part(0).appendText(Instant.now().toString() + " " + module + " " + code + "\n")
            }
        }
    }
    suspend fun read() = withContext(Dispatchers.IO) {
        lock.withLock { (2 downTo 0).map(::part).filter(File::isFile).joinToString("") { it.readText() } }
    }
    suspend fun clear() = withContext(Dispatchers.IO) { lock.withLock { (0..2).forEach { part(it).delete() } } }
    private companion object { val lock = Mutex(); val token = Regex("[A-Za-z0-9_]{1,80}") }
}
