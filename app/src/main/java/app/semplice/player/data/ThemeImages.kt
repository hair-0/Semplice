package app.semplice.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val fontKey = Regex("[0-9a-f]{64}\\.font")
internal fun fontFile(context: Context, name: String): File? =
    name.takeIf(fontKey::matches)?.let { File(File(context.filesDir, "typefaces"), it) }

internal data class WallpaperImage(val bitmap: Bitmap, val darkest: Int, val lightest: Int)

internal class ThemeImages(private val context: Context, private val settings: SettingsRepository) {
    private val folder get() = File(context.filesDir, "theme-backgrounds")
    private val edits = Mutex()
    private val images = object : LruCache<String, WallpaperImage>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: WallpaperImage) = value.bitmap.allocationByteCount
    }

    suspend fun replace(pack: ThemePack, uri: Uri, page: StylePage = StylePage.GLOBAL) = withContext(Dispatchers.IO) {
        edits.withLock {
            val old = settings.settings.first().background(pack, page)
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val sample = 1920f / maxOf(info.size.width, info.size.height).coerceAtLeast(1)
                if (sample < 1f) decoder.setTargetSize((info.size.width * sample).roundToInt().coerceAtLeast(1),
                    (info.size.height * sample).roundToInt().coerceAtLeast(1))
            }
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot store wallpaper")
            val name = UUID.randomUUID().toString().replace("-", "") + ".png"
            val dest = File(folder, name)
            try {
                dest.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Encoding failed") }
                withContext(NonCancellable) {
                    settings.setBackground(pack, old?.copy(file = name) ?: ThemeBackground(name), page)
                    old?.let { cleanInactive(setOf(it.file)) }
                }
            } catch (e: Exception) {
                // Cancellation after committing may arrive when returning to the original dispatcher.
                withContext(NonCancellable) {
                    if (settings.settings.first().background(pack, page)?.file != name) dest.delete()
                }
                throw e
            }
        }
    }

    suspend fun remove(pack: ThemePack, page: StylePage = StylePage.GLOBAL) = withContext(Dispatchers.IO + NonCancellable) {
        edits.withLock {
            val old = settings.settings.first().background(pack, page)
            settings.setBackground(pack, null, page)
            old?.let { cleanInactive(setOf(it.file)) }
        }
    }

    suspend fun importFont(slot: FontSlot, uri: Uri) = withContext(Dispatchers.IO) {
        installFontFile(null, { read -> requireNotNull(context.contentResolver.openInputStream(uri)).use(read) }) { style, name ->
            style.withFont(slot, name)
        }
    }

    suspend fun prefetchFont(font: CatalogFont) = withContext(Dispatchers.IO) {
        val dest = requireNotNull(fontFile(context, font.digest + ".font"))
        if (!dest.isFile) installFontFile(font.digest, { copy -> font.download(copy) }, null)
    }
    suspend fun installFont(font: CatalogFont, apply: (VisualStyle, String) -> VisualStyle) = withContext(Dispatchers.IO) {
        val dest = requireNotNull(fontFile(context, font.digest + ".font"))
        if (edits.withLock {
            if (dest.isFile) { settings.editVisual { apply(it, dest.name) }; true } else false
        }) return@withContext
        installFontFile(font.digest, { copy -> font.download(copy) }, apply)
    }

    private suspend fun installFontFile(expected: String?, read: suspend ((java.io.InputStream) -> Unit) -> Unit,
        apply: ((VisualStyle, String) -> VisualStyle)?) {
        val directory = File(context.filesDir, "typefaces").apply { mkdirs() }
        val temp = File.createTempFile("import-", ".tmp", directory)
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            read { input ->
                java.security.DigestOutputStream(temp.outputStream(), digest).use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        require(total <= 48L * 1024 * 1024)
                        output.write(buffer, 0, size)
                    }
                }
            }
            java.io.DataInputStream(temp.inputStream()).use { input ->
                require(input.readInt() in setOf(0x00010000, 0x4f54544f, 0x74727565))
            }
            android.graphics.fonts.Font.Builder(temp).build()
            val name = digest.digest().joinToString("") { "%02x".format(it) } + ".font"
            require(expected == null || name == expected + ".font")
            edits.withLock {
                val dest = requireNotNull(fontFile(context, name))
                if (!dest.exists()) check(temp.renameTo(dest))
                withContext(NonCancellable) {
                    if (apply == null) return@withContext
                    val before = references(settings.settings.first()) + name
                    try { settings.editVisual { apply(it, name) } } finally { cleanInactive(before) }
                }
            }
        } finally { temp.delete() }
    }

    suspend fun editVisual(change: (VisualStyle) -> VisualStyle) = changePreset { settings.editVisual(change) }

    internal suspend fun <T> exclusive(action: suspend () -> T): T = edits.withLock { action() }
    internal suspend fun unusedFontBytes(): Long {
        val protected = references(settings.settings.first())
        return catalogFonts.map { it.digest + ".font" }.filterNot { it in protected }.sumOf { fontFile(context, it)?.length() ?: 0L }
    }
    internal suspend fun cleanCatalogCache() = edits.withLock {
        val protected = references(settings.settings.first())
        for (font in catalogFonts) {
            val name = font.digest + ".font"
            if (name !in protected) fontFile(context, name)?.delete()
        }
    }

    private fun references(value: AppSettings) = value.snapshot().files + value.themePresets.flatMap { it.style.files }
    internal suspend fun cleanInactive(old: Set<String>) {
        val removed = old - references(settings.settings.first())
        removed.filterNot { name -> catalogFonts.any { it.digest + ".font" == name } }.forEach { fontFile(context, it)?.delete() }
        for (name in removed) if (name.matches(Regex("[0-9a-f]{32}\\.png"))) {
            File(folder, name).delete()
            images.snapshot().keys.filter { it.startsWith("$name:") }.forEach { images.remove(it) }
        }
    }

    suspend fun savePreset(name: String) = edits.withLock { settings.createPreset(name) }
    suspend fun renamePreset(id: String, name: String) = edits.withLock { settings.editPreset(id, name = name) }
    suspend fun updatePreset(id: String) = changePreset { settings.editPreset(id, replaceAppearance = true) }
    suspend fun deletePreset(id: String) = changePreset { settings.editPreset(id, remove = true) }
    suspend fun applyPreset(id: String) = changePreset { settings.applyPreset(id) }
    private suspend fun changePreset(action: suspend () -> Unit) = withContext(Dispatchers.IO + NonCancellable) {
        edits.withLock {
            val before = references(settings.settings.first())
            action()
            cleanInactive(before)
        }
    }

    suspend fun load(settings: ThemeBackground): WallpaperImage? = withContext(Dispatchers.IO) {
        val softwareRadius = if (Build.VERSION.SDK_INT < 31) settings.blur else 0
        val key = "${settings.file}:$softwareRadius"
        images.get(key) ?: BitmapFactory.decodeFile(File(folder, settings.file).path)?.let { original ->
            val bitmap = if (softwareRadius > 0) withContext(Dispatchers.Default) { softwareBlur(original, softwareRadius) }
                else original
            val result = withContext(Dispatchers.Default) { measureWallpaper(bitmap) }
            images.put(key, result)
            result
        }
    }
}

private fun measureWallpaper(bitmap: Bitmap): WallpaperImage {
    val sample = Bitmap.createScaledBitmap(bitmap, minOf(36, bitmap.width), minOf(36, bitmap.height), true)
    var darkest = Color.WHITE
    var lightest = Color.BLACK
    for (y in 0 until sample.height) for (x in 0 until sample.width) {
        val color = sample.getPixel(x, y)
        if (Color.alpha(color) < 26) continue
        if (Color.luminance(color) < Color.luminance(darkest)) darkest = color
        if (Color.luminance(color) > Color.luminance(lightest)) lightest = color
    }
    return WallpaperImage(bitmap, darkest, lightest)
}

/** Separable, bounded software fallback for Android versions before RenderEffect. */
internal fun softwareBlur(source: Bitmap, radius: Int): Bitmap {
    if (radius <= 0) return source
    val scale = (720f / maxOf(source.width, source.height)).coerceAtMost(1f)
    val width = (source.width * scale).roundToInt().coerceAtLeast(1)
    val height = (source.height * scale).roundToInt().coerceAtLeast(1)
    val bit = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    val swap = IntArray(width * height)
    bit.getPixels(pixels, 0, width, 0, 0, width, height)
    val window = (radius * minOf(width, height) / 400f).roundToInt().coerceAtLeast(1)
    repeat(3) {
        blurPass(pixels, swap, height, width, width, 1, window)
        blurPass(swap, pixels, width, height, 1, width, window)
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

private fun blurPass(src: IntArray, dst: IntArray, rows: Int, length: Int, rowStride: Int, stride: Int, radius: Int) {
    val count = radius * 2 + 1
    for (row in 0 until rows) {
        val start = row * rowStride
        fun sample(i: Int) = src[start + i.coerceIn(0, length - 1) * stride]
        var a = 0; var r = 0; var g = 0; var b = 0
        for (i in -radius..radius) {
            val color = sample(i)
            a += color ushr 24; r += color shr 16 and 255; g += color shr 8 and 255; b += color and 255
        }
        for (i in 0 until length) {
            dst[start + i * stride] = Color.argb(a / count, r / count, g / count, b / count)
            val add = sample(i + radius + 1)
            val drop = sample(i - radius)
            a += (add ushr 24) - (drop ushr 24)
            r += (add shr 16 and 255) - (drop shr 16 and 255)
            g += (add shr 8 and 255) - (drop shr 8 and 255)
            b += (add and 255) - (drop and 255)
        }
    }
}
