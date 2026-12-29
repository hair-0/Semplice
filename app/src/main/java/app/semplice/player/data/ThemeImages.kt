package app.semplice.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val fontKey = Regex("[0-9a-f]{64}\\.font")
internal fun fontFile(context: Context, name: String): File? =
    name.takeIf(fontKey::matches)?.let { File(File(context.filesDir, "typefaces"), it) }

internal data class WallpaperImage(val bitmap: Bitmap, val darkest: Int, val lightest: Int)
internal class MissingDraftImage(val filename: String) : IOException("Staged wallpaper unavailable")

internal class ThemeImages(private val context: Context, private val settings: SettingsRepository) {
    private val folder get() = File(context.filesDir, "theme-backgrounds")
    private val edits = Mutex()
    private val drafts = Mutex()
    private val decoders = Array(4) { Mutex() }
    private val budget = (Runtime.getRuntime().maxMemory() / 10).coerceIn(6L shl 20, 24L shl 20).toInt()
    internal fun trimMemory() = images.trimToSize(budget / 4)
    private val images = object : LruCache<String, WallpaperImage>(budget) {
        override fun sizeOf(key: String, value: WallpaperImage) = value.bitmap.allocationByteCount
    }

    private fun draftFolder(id: String): File {
        require(java.util.UUID.fromString(id).toString() == id)
        return File(context.cacheDir, "page-drafts/$id")
    }

    private fun source(settings: ThemeBackground, draftId: String?): File {
        val saved = File(folder, settings.file)
        return if (draftId == null || saved.isFile) saved else File(draftFolder(draftId), settings.file)
    }

    // Staging never changes DataStore or the set of committed theme assets. A process
    // death can leave only a cache file. A missing staged file fails closed on Apply.
    internal suspend fun stage(id: String, uri: Uri, old: ThemeBackground?): ThemeBackground = withContext(Dispatchers.IO) {
        val directory = draftFolder(id)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val staged = File.createTempFile("wallpaper-", ".tmp", directory)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { it.stageWallpaper(staged) }
            val probe = probeWallpaper(staged)
            val ext = try {
                if (probe.format in setOf("gif", "webp", "mp4")) probe.format
                else {
                    staged.outputStream().use { check(probe.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    "png"
                }
            } finally { probe.bitmap.recycle() }
            val name = staged.backgroundId() + "." + ext
            val dest = File(directory, name)
            drafts.withLock {
                // A previous attempt may have left a damaged cache file. Replace it
                // atomically with the newly probed copy, including on a retry.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                check(staged.renameTo(dest))
            }
            if (ext == "png") ThemeBackground(name, blur = 0, visibility = 100,
                surfaceOpacity = old?.surfaceOpacity ?: 80)
            else old?.copy(file = name) ?: ThemeBackground(name)
        } finally { staged.delete() }
    }

    internal suspend fun discardDraft(id: String) = withContext(Dispatchers.IO + NonCancellable) {
        drafts.withLock {
            draftFolder(id).deleteRecursively()
            images.snapshot().keys.filter { it.endsWith(":$id") }.forEach { images.remove(it) }
        }
    }

    internal suspend fun pruneDraft(id: String, current: PageEdit) = withContext(Dispatchers.IO) {
        drafts.withLock {
            val directory = draftFolder(id)
            val keep = setOfNotNull(current.light?.asset, current.dark?.asset)
            directory.listFiles()?.filter { backgroundFile.matches(it.name) && it.name !in keep }?.forEach { it.delete() }
            images.snapshot().keys.filter { it.endsWith(":$id") && it.substringBefore(':') !in keep }
                .forEach { images.remove(it) }
            val expiry = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            directory.parentFile?.listFiles()?.filter { it.isDirectory && it != directory && it.lastModified() < expiry }
                ?.forEach { it.deleteRecursively() }
        }
    }

    internal suspend fun hasApplied(page: StylePage, edit: PageEdit) = edits.withLock {
        settings.settings.first().snapshot().editPage(page) == edit
    }

    internal suspend fun applyDraft(id: String, page: StylePage, before: PageEdit, edit: PageEdit) =
        withContext(Dispatchers.IO + NonCancellable) {
            edits.withLock {
                val prior = references(settings.settings.first())
                // An old inactive custom file can have disappeared. It must not prevent
                // switching to cover/global/solid. Always verify new imports and active files.
                val staged = ThemePack.entries.mapNotNull { pack ->
                    val asset = edit.image(pack)?.asset ?: return@mapNotNull null
                    asset.takeIf { page != StylePage.PLAYER || edit.player[pack.name]?.source == BackgroundSource.CUSTOM ||
                        it != before.image(pack)?.asset }
                }.toSet()
                val added = mutableSetOf<String>()
                try {
                    for (name in staged) {
                        val dest = File(folder, name)
                        if (dest.isFile) {
                            if (name !in prior) check(dest.backgroundId() == name.substringBefore('.'))
                            continue
                        }
                        val file = File(draftFolder(id), name)
                        if (!file.isFile || file.backgroundId() != name.substringBefore('.')) throw MissingDraftImage(name)
                        check(folder.isDirectory || folder.mkdirs())
                        val temp = File.createTempFile("apply-", ".tmp", folder)
                        try {
                            file.copyTo(temp, overwrite = true)
                            check(temp.renameTo(dest))
                            added += name
                        } finally { temp.delete() }
                    }
                    settings.commitPage(page, before, edit)
                } finally { cleanInactive(prior + added) }
                discardDraft(id)
            }
        }

    suspend fun replace(pack: ThemePack, uri: Uri, page: StylePage = StylePage.GLOBAL) {
        val id = java.util.UUID.randomUUID().toString()
        try {
            val style = settings.settings.first().snapshot()
            val before = style.editPage(page)
            val imported = stage(id, uri, before.image(pack) ?: style.resolvePage(page, pack).wallpaper)
            applyDraft(id, page, before, before.withImage(pack, imported))
        } finally { discardDraft(id) }
    }

    suspend fun gradient(pack: ThemePack, page: StylePage, key: String) = changePreset {
        require(key in gradientKeys)
        val current = settings.settings.first().background(pack, page)
        settings.setBackground(pack, current?.copy(file = key) ?: ThemeBackground(key, blur = 0, visibility = 65), page)
    }

    internal fun movieFile(settings: ThemeBackground, draftId: String? = null): File {
        require(settings.kind == BackgroundKind.VIDEO)
        return source(settings, draftId)
    }

    internal suspend fun animation(settings: ThemeBackground, draftId: String? = null) = withContext(Dispatchers.IO) {
        require(settings.kind == BackgroundKind.ANIMATION)
        decodeAnimation(source(settings, draftId), settings.speed)
    }

    suspend fun remove(pack: ThemePack, page: StylePage = StylePage.GLOBAL) = changePreset {
        settings.setBackground(pack, null, page)
    }

    suspend fun importSprite(uris: List<Uri>) = withContext(Dispatchers.IO) {
        check(folder.isDirectory || folder.mkdirs())
        val tmp = File.createTempFile("sprite", ".tmp", folder)
        try {
            val name = stageSprite(context, uris, tmp)
            edits.withLock {
                val old = references(settings.settings.first()) + name
                val dest = File(folder, name)
                if (!dest.isFile) check(tmp.renameTo(dest))
                withContext(NonCancellable) {
                    try { settings.editVisual { it.copy(banner = it.banner.copy(custom = name, hero = 3)) } }
                    finally { cleanInactive(old) }
                }
            }
        } finally { tmp.delete() }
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
        val protected = settings.storedAppearanceFiles()
        return catalogFonts.map { it.digest + ".font" }.filterNot { it in protected }.sumOf { fontFile(context, it)?.length() ?: 0L }
    }
    internal suspend fun cleanCatalogCache() = edits.withLock {
        val protected = settings.storedAppearanceFiles()
        for (font in catalogFonts) {
            val name = font.digest + ".font"
            if (name !in protected) fontFile(context, name)?.delete()
        }
    }

    private fun references(value: AppSettings) = value.snapshot().files + value.themePresets.flatMap { it.style.files }
    internal suspend fun cleanInactive(old: Set<String>) {
        if (old.isEmpty()) return
        val active = try { settings.storedAppearanceFiles() }
        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { return } // Leave files intact if the saved references cannot be verified.
        val removed = old - active
        removed.filterNot { name -> catalogFonts.any { it.digest + ".font" == name } }.forEach { fontFile(context, it)?.delete() }
        for (name in removed) if (backgroundFile.matches(name) || spriteFile.matches(name)) {
            File(folder, name).delete()
            images.snapshot().keys.filter { it.startsWith("$name:") }.forEach { images.remove(it) }
        }
    }

    suspend fun savePreset(name: String) = edits.withLock { settings.createPreset(name) }
    suspend fun renamePreset(id: String, name: String) = edits.withLock { settings.editPreset(id, name = name) }
    suspend fun updatePreset(id: String) = changePreset { settings.editPreset(id, replaceAppearance = true) }
    suspend fun deletePreset(id: String) = changePreset { settings.editPreset(id, remove = true) }
    suspend fun applyPreset(id: String) = changePreset { settings.applyPreset(id) }
    suspend fun resetAppearance() = changePreset { settings.resetAppearance() }
    private suspend fun changePreset(action: suspend () -> Unit) = withContext(Dispatchers.IO + NonCancellable) {
        edits.withLock {
            val before = references(settings.settings.first())
            action()
            cleanInactive(before)
        }
    }

    suspend fun load(settings: ThemeBackground, thumbnail: Boolean = false, draftId: String? = null): WallpaperImage? = withContext(Dispatchers.IO) {
        if (settings.asset == null) return@withContext null
        val softwareRadius = if (Build.VERSION.SDK_INT < 31) settings.blur else 0
        val key = "${settings.file}:$softwareRadius:$thumbnail:$draftId"
        images.get(key) ?: decoders[key.hashCode() and 3].withLock {
            images.get(key)?.let { return@withLock it }
            val original = runCatching { probeWallpaper(source(settings, draftId), thumbnail).bitmap }.getOrNull()
                ?: return@withLock null
            val result = withContext(Dispatchers.Default) {
                measureWallpaper(if (softwareRadius > 0) softwareBlur(original, softwareRadius) else original)
            }
            if (result.bitmap.allocationByteCount <= budget) {
                if (draftId == null) images.put(key, result)
                else drafts.withLock {
                    if (source(settings, draftId).isFile) images.put(key, result)
                }
            }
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
