package app.semplice.player.script

import kotlinx.serialization.json.*
import okhttp3.HttpUrl

private val recordingId = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

/** Several providers also use HTTP 200 for an error envelope. Do not cache it or an empty result. */
internal fun cacheableCatalogReply(url: HttpUrl, response: JsonObject): Boolean {
    if (response.num("status") != 200L || "error" in response) return false
    val data = try { Json.parseToJsonElement(response.str("body").removePrefix("\uFEFF")) } catch (_: IllegalArgumentException) { return false }
    if (data is JsonObject && data["error"]?.let { it != JsonNull } == true) return false
    val (rows, title, identifier) = when (url.host) {
        "itunes.apple.com" -> Triple((data as? JsonObject)?.get("results"), "trackName", "trackId")
        "musicbrainz.org" -> Triple((data as? JsonObject)?.get("recordings"), "title", "id")
        "api.deezer.com" -> Triple((data as? JsonObject)?.get("data"), "title", "id")
        "lrclib.net" -> Triple(data, "trackName", "id")
        else -> return false
    }
    if (rows !is JsonArray) return false
    return rows.asSequence().take(if (url.host == "musicbrainz.org") 24 else 40).any { row ->
        if (row !is JsonObject) return@any false
        fun text(key: String) = (row[key] as? JsonPrimitive)?.let { it.isString && it.content.isNotBlank() } == true
        if (!text(title)) return@any false
        val id = row[identifier] as? JsonPrimitive ?: return@any false
        if (url.host == "musicbrainz.org") return@any id.isString && recordingId.matches(id.content)
        if (id.isString || (id.longOrNull ?: 0L) !in 1L..9_007_199_254_740_991L) return@any false
        fun lyric(key: String) = text(key) && row.getValue(key).jsonPrimitive.content.length <= 170_000
        url.host != "lrclib.net" || row["instrumental"] != JsonPrimitive(true) &&
            (lyric("syncedLyrics") || lyric("plainLyrics"))
    }
}

/** In-memory only. A response started before a permission change cannot repopulate this cache. */
internal class CatalogCache(private val maxBytes: Int = 2 * 1024 * 1024) {
    private data class Entry(val time: Long, val result: JsonObject, val weight: Int)
    private val entries = LinkedHashMap<String, Entry>(16, .75f, true)
    private var bytes = 0
    @Volatile var generation = 0L
        private set

    @Synchronized fun clear() {
        generation++
        entries.clear()
        bytes = 0
    }

    // Force-refresh is a barrier for pending writes, including a slower previous search for the same song.
    @Synchronized fun refresh(urls: List<HttpUrl>) {
        generation++
        for (url in urls) entries.remove(url.toString())?.let { bytes -= it.weight }
    }

    @Synchronized fun lookup(url: HttpUrl, now: Long): JsonObject? {
        val key = url.toString()
        val entry = entries[key] ?: return null
        if (now - entry.time in 0 until 300_000L) return entry.result
        entries.remove(key)
        bytes -= entry.weight
        return null
    }

    fun remember(url: HttpUrl, result: JsonObject, now: Long, started: Long) {
        val key = url.toString()
        val weight = 128 + 2 * (key.length + result.str("body").length)
        if (weight > maxBytes || !cacheableCatalogReply(url, result)) return
        synchronized(this) {
            if (started != generation) return
            val previous = entries[key]
            if (previous != null && previous.time > now) return
            bytes -= previous?.weight ?: 0
            entries[key] = Entry(now, result, weight)
            bytes += weight
            val iterator = entries.values.iterator()
            while (bytes > maxBytes && iterator.hasNext()) {
                bytes -= iterator.next().weight
                iterator.remove()
            }
        }
    }
}
