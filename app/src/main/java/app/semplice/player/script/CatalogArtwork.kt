package app.semplice.player.script

import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

/** Fallbacks may change the size of this image, never the release or host. */
internal fun artworkVariants(url: HttpUrl): List<HttpUrl> {
    require(catalogImage(url)) { "domain" }
    val file = url.pathSegments.last()
    val smaller = when {
        url.query != null -> emptyList()
        url.host == "coverartarchive.org" && file == "front-500" -> listOf("front-250", "front")
        url.host.endsWith(".mzstatic.com") && file.startsWith("600x600bb.") ->
            listOf("300x300bb", "100x100bb").map { it + file.removePrefix("600x600bb") }
        url.host.endsWith(".dzcdn.net") && file.startsWith("500x500-") ->
            listOf(file.replaceFirst("500x500-", "250x250-"))
        else -> emptyList()
    }
    return listOf(url) + smaller.map { url.newBuilder().setPathSegment(url.pathSize - 1, it).build() }
}

/** Retain validated compressed bytes from preview through approval. No disk cache or URL logging. */
internal class CatalogArtwork(private val budget: Int = 8 * 1024 * 1024) {
    private data class Key(val digest: String, val url: HttpUrl)
    private val entries = LinkedHashMap<Key, ByteArray>(16, .75f, true)
    private val requests = Array(16) { Mutex() }
    private var used = 0
    private var generation = 0

    @Synchronized fun clear() {
        entries.clear()
        used = 0
        generation++
    }

    suspend fun load(digest: String, url: HttpUrl, allowed: () -> Boolean,
        decode: (ByteArray) -> Boolean, fetch: suspend (HttpUrl) -> ByteArray): ByteArray {
        fun checkGrant() { if (!allowed()) throw MissingPluginAccess("network") }
        val key = Key(digest, url)
        return requests[key.hashCode() and 15].withLock {
            checkGrant()
            val stamp = synchronized(this) {
                entries[key]?.let { return@withLock it.copyOf() }
                generation
            }
            for (variant in artworkVariants(url)) {
                checkGrant()
                val data = try { fetch(variant) }
                catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (e.message in setOf("image_http_404", "image_http_410", "image_http_200")) continue
                    throw IOException(if (e.message == "image_http_429") "COVER_LIMIT" else "COVER_NETWORK", e)
                }
                checkGrant()
                if (data.isEmpty() || !decode(data)) continue
                synchronized(this) {
                    if (generation == stamp && data.size <= budget) {
                        used += data.size
                        entries[key] = data.copyOf()
                        val it = entries.values.iterator()
                        while (used > budget && it.hasNext()) {
                            used -= it.next().size
                            it.remove()
                        }
                    }
                }
                return@withLock data
            }
            throw IOException("COVER_MISSING")
        }
    }
}
