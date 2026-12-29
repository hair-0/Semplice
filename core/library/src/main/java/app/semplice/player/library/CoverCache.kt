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
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun customCoverFile(context: Context, id: String) =
    File(File(context.filesDir, "custom-covers"), MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray()).toHexString() + ".png")

class CoverCache(private val context: Context) {
    private val io = Dispatchers.IO.limitedParallelism(2)
    private val memoryBudget = (Runtime.getRuntime().maxMemory() / 18).coerceIn(4L shl 20, 16L shl 20).toInt()
    private val images = object : LruCache<String, Bitmap>(memoryBudget) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val misses = LruCache<String, Long>(512)
    private val writers = Array(32) { Mutex() }
    private val decoders = Array(16) { Mutex() }

    internal fun trimMemory() {
        images.trimToSize(images.size() / 2)
        misses.evictAll()
    }
    internal suspend fun <T> editCover(id: String, operation: suspend () -> T): T =
        writers[id.hashCode() and 31].withLock { operation() }

    // Refreshing a thumbnail after inspecting downloads does not invalidate a user's review.
    // Actual embedded changes are guarded separately by FileTags.pictureStamp.
    internal fun localStamp(id: String) = maxOf(file(id).lastModified(), sourceFile(id).lastModified())
    internal fun version(id: String) = revisions.value[id]?.edit ?: 0L
    private fun imageVersion(id: String) = revisions.value[id]?.image ?: 0L

    private val edits = Mutex()
    private data class Revision(val edit: Long = 0L, val image: Long = 0L)
    private val revisions = MutableStateFlow<Map<String, Revision>>(emptyMap())
    private fun file(id: String) = customCoverFile(context, id)
    internal fun revision(id: String) = revisions.map { it[id]?.image ?: 0L }.distinctUntilChanged()
    private fun changed(id: String, edit: Boolean = true) = revisions.update { all ->
        val old = all[id] ?: Revision()
        all + (id to Revision(if (edit) old.edit + 1 else old.edit, old.image + 1))
    }

    internal fun invalidate(id: String) = changed(id, edit = false)

    private fun sourceFile(id: String) = File(File(context.filesDir, "source-covers"), file(id).nameWithoutExtension + ".jpg")
    internal suspend fun coverBytes(id: String, source: Boolean = false): ByteArray? = withContext(io) {
        edits.withLock {
            val target = if (source) sourceFile(id) else file(id)
            if (!target.isFile) null else AtomicFile(target).openRead().use { it.readBytes() }
        }
    }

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
            val expected = MessageDigest.getInstance("SHA-256")
            val stream = atomic.startWrite()
            try {
                val output = java.security.DigestOutputStream(stream, expected)
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Cover encoding failed")
                output.flush()
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            } finally {
                bitmap.recycle()
            }
            // finishWrite can report rename errors only in system logs. Once the stream is
            // committed, failWrite would risk deleting the committed file on older Android.
            val actual = MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(atomic.openRead(), actual).use { input ->
                val block = ByteArray(16384)
                while (input.read(block) != -1) { /* hash the committed file */ }
            }
            if (!expected.digest().contentEquals(actual.digest())) throw IOException("Cover verification failed")
            changed(id)
        }
    }

    internal suspend fun clearOverride(id: String) = withContext(io) {
        edits.withLock { AtomicFile(file(id)).delete(); changed(id) }
    }

    internal suspend fun loadOverride(id: String, sizePx: Int): Bitmap? = withContext(io) {
        val size = sizePx.coerceIn(64, 1024)
        val key = "override:$id:${imageVersion(id)}:$size"
        images.get(key)?.let { return@withContext it }
        val path = file(id).path
        if (!File(path).isFile) return@withContext null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        if (longest < 1) return@withContext null
        var sample = 1
        while (longest / (sample * 2) >= size) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        BitmapFactory.decodeFile(path, options)?.also { images.put(key, it) }
    }

    internal data class Read(val bitmap: Bitmap?, val retryable: Boolean = false)

    suspend fun load(track: Track, sizePx: Int): Bitmap? =
        decoders[track.id.hashCode() and 15].withLock { loadOnce(track, sizePx, player = false).bitmap }

    // Never let a list thumbnail miss (e.g. a temporarily unavailable provider) suppress
    // a full player read. The player separately bounds retries and observes cover revisions.
    internal suspend fun loadPlayer(track: Track, sizePx: Int): Read =
        decoders[track.id.hashCode() and 15].withLock { loadOnce(track, sizePx, player = true) }

    private suspend fun loadOnce(track: Track, sizePx: Int, player: Boolean): Read {
        loadOverride(track.id, sizePx)?.let { return Read(it) }
        val size = sizePx.coerceIn(64, 640)
        val key = "${track.id}:${track.uri}:${track.documentUri}:${track.dateModified}:${track.size}:$size:${imageVersion(track.id)}"
        images.get(key)?.let { return Read(it) }
        if (!player && (misses.get(key) ?: 0L) > SystemClock.elapsedRealtime()) return Read(null)
        return withContext(io) {
            val uri = Uri.parse(track.uri)
            fun thumbnail() = if (track.volume != null && track.documentUri != track.uri) {
                runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull()
            } else null
            val source = sourceFile(track.id)
            val preferTags = track.ownedByApp || source.isFile
            var failed = false
            fun embedded(): Bitmap? = try {
                retrieve(uri)?.let { bytes -> decode(bytes, size).also { if (it == null) failed = true } }
            } catch (_: Exception) {
                failed = true
                null
            }
            val picture = if (preferTags) taggedPicture(uri, size) ?: embedded()
                else embedded() ?: if (player) taggedPicture(uri, size) else null
            val cover = picture ?: source.takeIf { it.isFile }?.let {
                runCatching { decode(AtomicFile(it).readFully(), size) }.getOrNull().also { if (it == null) failed = true }
            } ?: thumbnail()
            if (cover == null) misses.put(key, SystemClock.elapsedRealtime() + if (failed) 2_000L else 60_000L)
            else {
                misses.remove(key)
                images.put(key, cover)
            }
            Read(cover, retryable = cover == null && failed)
        }
    }

    private fun taggedPicture(uri: Uri, size: Int): Bitmap? = runCatching {
        val fd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
        val pictures = com.kyant.taglib.TagLib.getPictures(fd.detachFd()).orEmpty()
        (pictures.firstOrNull { it.pictureType.equals("Front Cover", true) } ?: pictures.firstOrNull())
            ?.data?.let { decode(it, size) }
    }.getOrNull()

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
        while (dimension / (sample * 2) >= size) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }.getOrNull()
}
