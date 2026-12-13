package app.semplice.player.info

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.LruCache
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@kotlinx.serialization.Serializable internal data class PhotoCredit(val author: String, val license: String, val source: String)
internal data class PortraitBytes(val data: ByteArray, val credit: PhotoCredit)
internal data class ArtistPhoto(val bitmap: Bitmap, val credit: PhotoCredit)

/** Only a verified MusicBrainz identity linked to the displayed track can initiate a lookup. */
internal class ArtistPhotos(context: Context, private val dao: InfoDao, private val provider: MusicInfoProvider,
    private val allowed: suspend () -> Boolean) {
    private val root = File(context.cacheDir, "artist-portraits")
    private val lock = Mutex()
    private val retryAt = LruCache<String, Long>(240)
    private val io = Dispatchers.IO.limitedParallelism(2)
    private var generation = 0L

    suspend fun clear() = withContext(io) {
        lock.withLock {
            generation++
            root.deleteRecursively()
            retryAt.evictAll()
        }
    }

    private fun decode(bytes: ByteArray, pixels: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val edge = maxOf(opts.outWidth, opts.outHeight)
        if (edge !in 1..8192) return null
        opts.inJustDecodeBounds = false
        val target = pixels.coerceIn(48, 512)
        while (edge / opts.inSampleSize > target * 2) opts.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun cached(file: File, pixels: Int): ArtistPhoto? {
        if (!file.exists() || file.length() > 1_060_000) return null
        return runCatching {
            DataInputStream(AtomicFile(file).openRead().buffered()).use { input ->
                val credit = PhotoCredit(input.readUTF(), input.readUTF(), input.readUTF())
                require(credit.source.startsWith("https://commons.wikimedia.org/"))
                ArtistPhoto(requireNotNull(decode(input.readBytes(), pixels)), credit)
            }
        }.getOrNull()
    }

    private fun write(file: File, picture: PortraitBytes) {
        if (!root.isDirectory && !root.mkdirs()) return
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            DataOutputStream(output).apply {
                writeUTF(picture.credit.author)
                writeUTF(picture.credit.license)
                writeUTF(picture.credit.source)
                write(picture.data)
                flush()
            }
            atomic.finishWrite(output)
        } catch (e: Exception) { atomic.failWrite(output); throw e }
        var used = 0L
        root.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach {
            used += it.length()
            if (used > 12L * 1024 * 1024) it.delete()
        }
    }

    suspend fun load(uid: String, sample: String?, pixels: Int): ArtistPhoto? = withContext(io) {
        if (!uid.startsWith("artist:mb:") || !musicId.matches(uid) || sample == null ||
            dao.link(sample, ARTIST)?.uid != uid) return@withContext null
        val file = File(root, hashInfo(uid))
        val (epoch, old) = lock.withLock { generation to cached(file, pixels) }
        val now = System.currentTimeMillis()
        if (old != null && now - file.lastModified() in 0 until 86_400_000L) return@withContext old
        if (!allowed()) return@withContext old
        synchronized(retryAt) {
            if ((retryAt.get(uid) ?: 0L) > now) return@withContext old
            retryAt.put(uid, now + 300_000L)
        }
        try {
            val bytes = provider.portrait(uid) ?: return@withContext old
            val photo = ArtistPhoto(decode(bytes.data, pixels) ?: return@withContext old, bytes.credit)
            if (!allowed() || dao.link(sample, ARTIST)?.uid != uid) return@withContext old
            lock.withLock {
                if (epoch != generation) return@withContext null
                write(file, bytes)
            }
            photo
        } catch (e: CancellationException) { retryAt.remove(uid); throw e }
        catch (_: Exception) { old }
    }
}
