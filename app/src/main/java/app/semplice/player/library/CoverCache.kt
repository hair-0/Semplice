package app.semplice.player.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CoverCache(private val context: Context) {
    private val io = Dispatchers.IO.limitedParallelism(2)
    private val images = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val misses = LruCache<String, Boolean>(512)

    suspend fun load(track: Track, sizePx: Int): Bitmap? {
        val size = sizePx.coerceIn(64, 640)
        val key = track.id + ":" + track.uri + ":" + track.dateModified + ":" + track.size + ":" + size
        images.get(key)?.let { return it }
        if (misses.get(key) == true) return null
        return withContext(io) {
            images.get(key)?.let { return@withContext it }
            if (misses.get(key) == true) return@withContext null
            val uri = Uri.parse(track.uri)
            val bitmap = if (track.volume != null && track.documentUri != track.uri) {
                runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull()
            } else null
            val cover = bitmap ?: embedded(uri, size)
            if (cover == null) misses.put(key, true) else images.put(key, cover)
            cover
        }
    }

    private fun embedded(uri: Uri, size: Int): Bitmap? = runCatching {
        val reader = MediaMetadataRetriever()
        val bytes = try {
            reader.setDataSource(context, uri)
            reader.embeddedPicture
        } finally {
            reader.release()
        }
        if (bytes == null || bytes.size > 12 * 1024 * 1024) return@runCatching null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val dimension = maxOf(options.outWidth, options.outHeight)
        if (dimension < 1 || dimension > 32768) return@runCatching null
        var sample = 1
        while (dimension / sample > size * 2) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }.getOrNull()
}
