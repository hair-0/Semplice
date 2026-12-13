package app.semplice.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable data class PixelSceneOptions(
    val visible: Boolean = true, val hero: Int = 0, val automatic: Boolean = true,
    val period: Int = 0, val height: Int = 94, val radius: Int = 16, val speed: Int = 100,
    val custom: String? = null,
)

internal fun pixelPeriod(hour: Int) = when (hour) {
    in 5..10 -> 0
    in 11..16 -> 1
    in 17..19 -> 2
    else -> 3
}

@Serializable internal data class SpriteSpec(val version: Int, val frames: Int, val fps: Int, val rows: Int = 4) {
    fun valid(width: Int, height: Int): Boolean = version == 1 && frames in 1..32 && fps in 1..20 &&
        rows in listOf(1, 4) && width % frames == 0 && height % rows == 0 &&
        width / frames in 8..256 && height / rows in 8..256 && width.toLong() * height <= 2_097_152
}

internal val spriteFile = Regex("[0-9a-f]{64}\\.sprite")
internal class SpriteSheet(val spec: SpriteSpec, val bitmap: Bitmap)
private const val maxPng = 2 * 1024 * 1024

internal fun decodeSprite(file: File): SpriteSheet {
    require(file.length() in 1L..(maxPng + 4100).toLong())
    val bytes = file.readBytes()
    val size = ByteBuffer.wrap(bytes).int
    require(size in 1..4096 && bytes.size > size + 4)
    val spec = Json.decodeFromString<SpriteSpec>(String(bytes, 4, size, Charsets.UTF_8))
    val offset = 4 + size
    require(ByteBuffer.wrap(bytes, offset, 8).long == 0x89504e470d0a1a0aUL.toLong())
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, offset, bytes.size - offset, opts)
    require(spec.valid(opts.outWidth, opts.outHeight) && opts.outMimeType == "image/png")
    return SpriteSheet(spec, requireNotNull(BitmapFactory.decodeByteArray(bytes, offset, bytes.size - offset)))
}

internal fun stageSprite(context: Context, sources: List<Uri>, file: File): String {
    require(sources.size == 2)
    val parts = sources.map { uri ->
        require(uri.scheme == "content")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(output.size() + n <= maxPng)
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
    }
    val png = parts.single { it.firstOrNull() == 0x89.toByte() }
    val spec = parts.single { it !== png }
    require(spec.size in 1..4096)
    file.outputStream().buffered().use {
        it.write(ByteBuffer.allocate(4).putInt(spec.size).array())
        it.write(spec)
        it.write(png)
    }
    decodeSprite(file).bitmap.recycle()
    return MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toHexString() + ".sprite"
}
