package app.semplice.player.script

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only manifest icons go here. The verified package digest changes with any asset change. */
internal class PluginIcons(private val store: PackageStore) {
    private val loading = Mutex()
    private var generation = 0L
    private val cache = object : LruCache<String, Bitmap>(1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(plugin: InstalledPlugin): Bitmap? = cache.get(plugin.digest)

    suspend fun load(plugin: InstalledPlugin): Bitmap? {
        val path = plugin.manifest.icon ?: return null
        cached(plugin)?.let { return it }
        return withContext(Dispatchers.IO) {
            loading.withLock {
                cached(plugin)?.let { return@withLock it }
                val started = synchronized(cache) { generation }
                val bytes = store.asset(plugin.manifest.id, path, plugin.digest)
                val image = decodeIcon(bytes, 96) ?: return@withLock null
                currentCoroutineContext().ensureActive()
                synchronized(cache) {
                    if (generation == started) cache.put(plugin.digest, image)
                }
                image
            }
        }
    }

    fun clear() {
        synchronized(cache) {
            generation++
            cache.evictAll()
        }
    }
}
