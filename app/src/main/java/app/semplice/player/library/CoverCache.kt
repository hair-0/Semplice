package app.semplice.player.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    private val edits = Mutex()
    private val revisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    private fun file(id: String) = File(File(context.filesDir, "custom-covers"), MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".png")
    internal fun revision(id: String) = revisions.map { it[id] ?: 0L }.distinctUntilChanged()
    private fun changed(id: String) = revisions.update { it + (id to ((it[id] ?: 0L) + 1)) }

    internal fun invalidate(id: String) = changed(id)

    private fun sourceFile(id: String) = File(File(context.filesDir, "source-covers"), file(id).nameWithoutExtension + ".jpg")
    internal suspend fun hasSource(id: String) = withContext(io) { sourceFile(id).isFile }

    // A source fallback is distinct from a manually chosen cover. A future embedded
    // picture takes precedence, and clearing a user override can reveal the source.
    internal suspend fun updateSource(id: String, bytes: ByteArray?) = withContext(io) {
        edits.withLock {
            val target = sourceFile(id)
            val atomic = AtomicFile(target)
            if (bytes == null) atomic.delete() else {
                check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                val output = atomic.startWrite()
                try {
                    output.write(bytes)
                    atomic.finishWrite(output)
                } catch (e: Exception) {
                    atomic.failWrite(output)
                    throw e
                }
            }
            changed(id)
        }
    }

    internal suspend fun hasOverride(id: String) = withContext(io) { file(id).isFile }

    internal suspend fun setOverride(id: String, uri: Uri) =
        replace(id) { ImageDecoder.createSource(context.contentResolver, uri) }

    internal suspend fun setOverride(id: String, bytes: ByteArray) =
        replace(id) { ImageDecoder.createSource(ByteBuffer.wrap(bytes)) }

    private suspend fun replace(id: String, source: () -> ImageDecoder.Source) = withContext(io) {
        val bitmap = ImageDecoder.decodeBitmap(source()) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            require(longest in 1..32_768)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (longest > 1024) decoder.setTargetSize((info.size.width * 1024L / longest).toInt().coerceAtLeast(1),
                (info.size.height * 1024L / longest).toInt().coerceAtLeast(1))
        }
        edits.withLock {
            val target = file(id)
            check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            val atomic = AtomicFile(target)
            val stream = atomic.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException("Cover encoding failed")
                atomic.finishWrite(stream)
                changed(id)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
        }
    }

    internal suspend fun clearOverride(id: String) = withContext(io) {
        edits.withLock { AtomicFile(file(id)).delete(); changed(id) }
    }

    internal suspend fun loadOverride(id: String, sizePx: Int): Bitmap? = withContext(io) {
        val size = sizePx.coerceIn(64, 1024)
        val key = "override:$id:${revisions.value[id] ?: 0L}:$size"
        images.get(key)?.let { return@withContext it }
        val path = file(id).path
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        if (longest < 1) return@withContext null
        var sample = 1
        while (longest / sample > size * 2) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        BitmapFactory.decodeFile(path, options)?.also { images.put(key, it) }
    }

    suspend fun load(track: Track, sizePx: Int): Bitmap? {
        loadOverride(track.id, sizePx)?.let { return it }
        val size = sizePx.coerceIn(64, 640)
        val key = track.id + ":" + track.uri + ":" + track.dateModified + ":" + track.size + ":" + size + ":" + (revisions.value[track.id] ?: 0L)
        images.get(key)?.let { return it }
        if (misses.get(key) == true) return null
        return withContext(io) {
            images.get(key)?.let { return@withContext it }
            if (misses.get(key) == true) return@withContext null
            val uri = Uri.parse(track.uri)
            fun thumbnail() = if (track.volume != null && track.documentUri != track.uri) {
                runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull()
            } else null
            val source = sourceFile(track.id)
            val cover = if (track.ownedByApp || source.isFile) {
                embedded(uri, size, useTagLib = true) ?: source.takeIf { it.isFile }?.let {
                    runCatching { decode(AtomicFile(it).readFully(), size) }.getOrNull()
                } ?: thumbnail()
            } else thumbnail() ?: embedded(uri, size)
            if (cover == null) misses.put(key, true) else images.put(key, cover)
            cover
        }
    }

    private fun embedded(uri: Uri, size: Int, useTagLib: Boolean = false): Bitmap? {
        if (useTagLib) {
            val artwork = runCatching {
                val fd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
                com.kyant.taglib.TagLib.getPictures(fd.detachFd()).orEmpty().firstOrNull()?.data?.let { decode(it, size) }
            }.getOrNull()
            if (artwork != null) return artwork
        }
        return runCatching { retrieve(uri)?.let { decode(it, size) } }.getOrNull()
    }

    private fun retrieve(uri: Uri): ByteArray? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            reader.embeddedPicture
        } finally {
            reader.release()
        }
    }

    private fun decode(bytes: ByteArray, size: Int): Bitmap? = runCatching {
        if (bytes.size > 12 * 1024 * 1024) return@runCatching null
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
