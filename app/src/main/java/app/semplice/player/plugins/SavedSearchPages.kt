package app.semplice.player.plugins

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val pageLifetimeMs = 86_400_000L
private const val maxPageBytes = 65_536

/** Each provider owns a small cache of submitted keywords. Media addresses and continuations are never saved. */
internal class SavedSearchPages(root: File, provider: String, private val wallTime: () -> Long = System::currentTimeMillis) {
    private val dir = File(root, provider)
    private val lock = Any()

    init { require(provider == BILI_ID || provider == YOUTUBE_ID) }

    private fun file(keyword: String): File = File(dir,
        MessageDigest.getInstance("SHA-256").digest(searchKey(keyword).encodeToByteArray()).toHexString() + ".json")

    private fun validKeyword(keyword: String) = keyword.isNotBlank() && keyword.length <= 250 && !keyword.contains("://")

    suspend fun read(keyword: String): PluginSearchPage? = withContext(Dispatchers.IO) {
        if (!validKeyword(keyword)) return@withContext null
        synchronized(lock) {
            val target = file(keyword)
            if (!target.isFile) return@synchronized null
            if (wallTime() - target.lastModified() !in 0 until pageLifetimeMs || target.length() !in 1L..maxPageBytes.toLong()) {
                target.delete()
                return@synchronized null
            }
            try {
                val rows = Json.decodeFromString<List<SavedSearchResult>>(target.readText())
                if (rows.size in 1..30) PluginSearchPage(rows.map(SavedSearchResult::asResult), null, stale = true) else null
            } catch (_: IOException) { null }
            catch (_: IllegalArgumentException) { target.delete(); null }
        }
    }

    suspend fun write(keyword: String, page: PluginSearchPage, current: () -> Boolean) = withContext(Dispatchers.IO) {
        if (page.stale || page.results.isEmpty() || !validKeyword(keyword)) return@withContext
        val bytes = Json.encodeToString(page.results.take(30).map(::SavedSearchResult)).encodeToByteArray()
        if (bytes.size > maxPageBytes) return@withContext
        synchronized(lock) {
            if (!current() || !dir.isDirectory && !dir.mkdirs()) return@synchronized
            try {
                val dest = file(keyword)
                val temp = File(dir, "pending")
                temp.writeBytes(bytes)
                Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                val now = wallTime()
                dest.setLastModified(now)
                val entries = dir.listFiles().orEmpty().filter { it != dest }.sortedByDescending(File::lastModified)
                entries.forEachIndexed { index, entry ->
                    if (index >= 19 || now - entry.lastModified() !in 0 until pageLifetimeMs) entry.delete()
                }
            } catch (_: IOException) { /* Discardable cache. The fresh network response is still usable. */ }
        }
    }

    suspend fun remove(keywords: Set<String>?) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val files = keywords?.map(::file) ?: dir.listFiles().orEmpty().toList()
            for (entry in files) if (entry.exists() && !entry.delete()) throw IOException("Could not clear search cache")
        }
    }

    @Serializable private data class SavedSearchResult(val id: String, val title: String, val artist: String,
        val duration: Long, val artwork: String?, val album: String, val year: Int?, val number: Int?) {
        constructor(result: PluginSearchResult) : this(result.sourceId, result.title, result.artist, result.durationMs,
            result.artwork?.toString(), result.album, result.releaseYear, result.trackNumber)
        fun asResult() = PluginSearchResult(id, title, artist, duration, artwork?.toHttpUrlOrNull(), album, year, number)
    }
}
