package app.semplice.player.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Bound each import before allocating any decoded image or writing a theme reference. */
internal const val maxThemeAssetBytes = 52_000_000L

internal suspend fun InputStream.stageWallpaper(target: File) {
    val job = currentCoroutineContext()
    target.outputStream().use { out ->
        var total = 0L
        val buffer = ByteArray(65536)
        while (true) {
            job.ensureActive()
            val read = read(buffer)
            if (read < 0) break
            total += read
            require(total <= maxThemeAssetBytes)
            out.write(buffer, 0, read)
        }
        require(total > 0)
    }
}

internal fun File.backgroundId(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    // Match the 32 hex digit names used by the original static backgrounds.
    return digest.digest().toHexString().take(32)
}

internal data class WallpaperProbe(val bitmap: Bitmap, val format: String)

private fun ImageDecoder.configure(info: ImageDecoder.ImageInfo, maxDimension: Int) {
    val width = info.size.width
    val height = info.size.height
    require(width in 1..32768 && height in 1..32768)
    if (info.isAnimated) require(width.toLong() * height <= 8_388_608)
    val scale = maxDimension.toFloat() / maxOf(width, height)
    if (scale < 1f) setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

/** Sniff the actual content. Provider names and MIME types are not reliable. */
internal fun probeWallpaper(file: File, thumbnail: Boolean = false): WallpaperProbe {
    require(file.length() in 1..maxThemeAssetBytes)
    val header = ByteArray(12).also { data -> java.io.DataInputStream(file.inputStream()).use { it.readFully(data) } }
    // HEIF, AVIF and MP4 all have a file type box. Give the platform image
    // decoder first refusal, including brands added by newer Android versions.
    return try {
        decodeWallpaperImage(file, thumbnail)
    } catch (unsupported: IOException) {
        if (String(header, 4, 4, Charsets.US_ASCII) != "ftyp") throw unsupported
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(file.path)
            fun field(key: Int) = metadata.extractMetadata(key)
            require(field(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) == "video/mp4")
            require(field(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            require((field(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) > 0)
            val width = requireNotNull(field(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull())
            val height = requireNotNull(field(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull())
            require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 8_847_360)
            val extent = if (thumbnail) 480 else 1280
            val frame = requireNotNull(metadata.getScaledFrameAtTime(0L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, extent, extent))
            WallpaperProbe(frame, "mp4")
        } finally { metadata.release() }
    }
}

private fun decodeWallpaperImage(file: File, thumbnail: Boolean): WallpaperProbe {
    var format = "image"
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.configure(info, if (thumbnail) 480 else if (info.isAnimated) 1280 else 1920)
        format = when {
            info.isAnimated && info.mimeType == "image/gif" -> "gif"
            info.isAnimated && info.mimeType == "image/webp" -> "webp"
            info.mimeType == "image/png" -> "png"
            else -> "image"
        }
    }
    return WallpaperProbe(bitmap, format)
}

internal fun decodeAnimation(file: File, speed: Int): AnimatedImageDrawable {
    require(file.length() in 1..maxThemeAssetBytes)
    val source = if (speed == 100) ImageDecoder.createSource(file) else {
        // A private mapping copies only pages whose frame durations we modify, not
        // the whole 52 MB file. Changes are never written to the shared theme asset.
        val bytes = FileChannel.open(file.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE).use {
            it.map(FileChannel.MapMode.PRIVATE, 0, it.size())
        }
        retimeAnimation(bytes, file.extension, speed)
        ImageDecoder.createSource(bytes)
    }
    val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ -> decoder.configure(info, 1280) }
    require(drawable is AnimatedImageDrawable)
    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
    return drawable
}

internal fun retimeAnimation(bytes: ByteBuffer, extension: String, speed: Int) {
    require(speed in 50..200)
    val length = bytes.limit()
    fun byte(i: Int) = bytes[i].toInt() and 255
    fun shift(start: Int, count: Int, max: Int) {
        var duration = 0
        for (i in 0 until count) duration = duration or (byte(start + i) shl (8 * i))
        if (duration == 0) return
        val changed = (duration * 100.0 / speed).roundToInt().coerceIn(if (count == 2) 2 else 10, max)
        for (i in 0 until count) bytes.put(start + i, (changed ushr (8 * i)).toByte())
    }
    if (extension == "webp") {
        var offset = 12
        val chunks = bytes.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        while (offset + 8 <= length) {
            val size = chunks.getInt(offset + 4)
            require(size in 0..(length - offset - 8))
            if (chunks.getInt(offset) == 0x464D4E41) { // "ANMF" in little endian
                require(size >= 16)
                shift(offset + 8 + 12, 3, 0xFFFFFF)
            }
            offset += 8 + size + (size and 1)
        }
        return
    }
    require(extension == "gif" && length >= 13)
    fun table(flags: Int) = if (flags and 128 != 0) 3 shl ((flags and 7) + 1) else 0
    var offset = 13 + table(byte(10))
    while (offset < length) {
        when (byte(offset)) {
            0x3B -> return
            0x21 -> {
                if (byte(offset + 1) == 0xF9 && byte(offset + 2) == 4) shift(offset + 4, 2, 0xFFFF)
                offset += 2
            }
            0x2C -> offset += 11 + table(byte(offset + 9))
            else -> error("Unexpected GIF block")
        }
        // Skip all sub-blocks (including compressed pixels) without scanning their contents.
        while (offset < length) {
            val count = byte(offset++)
            if (count == 0) break
            require(count <= length - offset)
            offset += count
        }
    }
}
