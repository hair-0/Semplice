package app.semplice.player.data

import android.content.Context
import android.net.Uri
import app.semplice.player.ai.AiProfiles
import app.semplice.player.ai.validPrompts
import app.semplice.player.ai.currentTaskSettings
import app.semplice.player.playback.removeRetiredLyricIndex
import app.semplice.player.playback.SongTextMode
import app.semplice.player.sempliceGraph
import app.semplice.player.script.PortablePluginSettings
import app.semplice.player.script.validatePluginSettings
import app.semplice.player.info.InfoBackup
import app.semplice.player.info.MusicInfoRepository
import app.semplice.player.ai.ProfileSettings
import app.semplice.player.playback.EffectSettings
import app.semplice.player.playback.SessionAudioEffects
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.*

@Serializable private data class ConfigManifest(val version: Int, val settings: Map<String, String>,
    val models: ProfileSettings, val assets: Map<String, String>, val locale: String? = null,
    val effects: EffectSettings? = null, val associations: InfoBackup? = null, val userPreferences: UserPreferences? = null)

@Serializable private data class UserPreferences(val prompts: Map<String, String>, val songLanguage: SongTextMode?,
    val accounting: app.semplice.player.ai.AiPreferences? = null, val plugins: List<PortablePluginSettings> = emptyList()) {
    fun currentTasks() = copy(prompts = prompts.currentTaskSettings(), accounting = accounting?.currentTasks())
}

private const val maxEntries = 256
private const val maxManifestBytes = 8_000_000L
private const val maxAssetBytes = maxThemeAssetBytes
private const val maxUnpackedBytes = 256L * 1024 * 1024
// Also allow uncompressed ZIP blocks, entry headers and the central directory.
private const val maxArchiveBytes = maxUnpackedBytes + 4L * 1024 * 1024

internal class ConfigArchive(private val context: Context, private val settings: SettingsRepository,
    private val images: ThemeImages, private val models: AiProfiles, private val effects: SessionAudioEffects,
    private val info: MusicInfoRepository) {
    internal val library by lazy { LibraryArchive(context, this) }
    internal val operation = Mutex()
    private fun allowed(name: String) = backgroundFile.matches(name) || spriteFile.matches(name) || fontFile(context, name) != null
    private fun path(name: String): File {
        require(allowed(name))
        return if (name.endsWith(".font")) requireNotNull(fontFile(context, name))
            else File(File(context.filesDir, "theme-backgrounds"), name)
    }
    private fun digest(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        digest.digest().toHexString()
    }

    suspend fun export(uri: Uri, plugins: Boolean = false) = operation.withLock {
        val extras = if (plugins) context.sempliceGraph.scripts.store.exportPreferences() else emptyList()
        exportLocked(uri, extras)
    }
    internal suspend fun exportLocked(uri: Uri, plugins: List<PortablePluginSettings> = emptyList()) = withContext(Dispatchers.IO) { images.exclusive {
        val data = settings.exportValues()
        val assets = settings.assetsFor(data).associateWith { digest(path(it)) }
        val locale = when (androidx.appcompat.app.AppCompatDelegate.getApplicationLocales()[0]?.language) {
            "en" -> "en"
            "zh" -> "zh-CN"
            else -> ""
        }
        val manifest = Json.encodeToString(ConfigManifest(7, data, models.publicSettings(), assets, locale,
            effects.snapshot(), info.backup(), UserPreferences(models.prompts.snapshot().values, context.sempliceGraph.languages.own(null), models.meter.options.value, plugins))).encodeToByteArray()
        val sizes = assets.keys.map { path(it).length() }
        require(assets.size < maxEntries && manifest.size <= maxManifestBytes &&
            sizes.all { it <= maxAssetBytes } && sizes.sum() + manifest.size <= maxUnpackedBytes)
        val temp = File.createTempFile("config-", ".zip", context.cacheDir)
        try {
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest); zip.closeEntry()
                for (name in assets.keys) {
                    zip.putNextEntry(ZipEntry("assets/$name"))
                    path(name).inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                }
            }
            require(temp.length() in 1..maxArchiveBytes)
            ZipFile(temp).use { zip ->
                check(zip.size() == 1 + assets.size)
                check(zip.getInputStream(requireNotNull(zip.getEntry("manifest.json"))).use {
                    it.matchesExport(manifest.size.toLong(), MessageDigest.getInstance("SHA-256").digest(manifest))
                })
                for ((name, hash) in assets) {
                    ensureActive()
                    val entry = requireNotNull(zip.getEntry("assets/$name"))
                    check(entry.size in 0..maxAssetBytes && zip.getInputStream(entry).use {
                        it.matchesExport(entry.size, hash.hexToByteArray())
                    })
                }
            }
            context.publishExport(uri, temp)
        } finally { temp.delete() }
    } }

    suspend fun restore(uri: Uri, plugins: Boolean = false) = operation.withLock { restoreLocked(uri, plugins) }
    internal suspend fun restoreLocked(uri: Uri, plugins: Boolean = false) = withContext(Dispatchers.IO) { images.exclusive {
        val previousAssets = settings.assetsFor(settings.exportValues())
        val staging = Files.createTempDirectory(context.cacheDir.toPath(), "restore-").toFile()
        val installed = mutableListOf<File>()
        var committed = false
        try {
            val seen = hashSetOf<String>()
            var total = 0L
            val archive = File(staging, "backup.zip")
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                archive.outputStream().use { input.copyBoundedTo(it, maxArchiveBytes) }
            }
            // ZipFile validates the central directory. A stream of local entries alone may be a torn backup.
            ZipFile(archive).use { zip ->
                require(zip.size() in 1..maxEntries)
                for (entry in zip.entries()) {
                    val name = entry.name
                    require(!entry.isDirectory && seen.add(name))
                    val manifest = name == "manifest.json"
                    require(manifest || name.startsWith("assets/") && allowed(name.removePrefix("assets/")))
                    val dest = File(staging, name.substringAfterLast('/'))
                    val limit = minOf(maxUnpackedBytes - total, if (manifest) maxManifestBytes else maxAssetBytes)
                    require(entry.size in 0..limit)
                    val crc = CRC32()
                    CheckedInputStream(zip.getInputStream(entry), crc).use { input ->
                        val size = dest.outputStream().use { input.copyBoundedTo(it, entry.size) }
                        require(size == entry.size && crc.value == entry.crc)
                        total += size
                    }
                }
            }
            val spec = Json.decodeFromString<ConfigManifest>(File(staging, "manifest.json").readText())
            require(spec.version in 1..7 && settings.assetsFor(spec.settings) == spec.assets.keys)
            require((spec.version >= 4) == (spec.associations != null))
            require((spec.version >= 5) == (spec.userPreferences != null))
            val user = spec.userPreferences?.currentTasks()?.let {
                require(spec.version >= 7 || it.plugins.isEmpty())
                validatePluginSettings(it.plugins)
                if (plugins) it else it.copy(plugins = emptyList())
            }
            user?.let { require(validPrompts(it.prompts)); it.accounting?.validate() }
            spec.associations?.validate()
            spec.effects?.validate()
            require(seen == spec.assets.keys.mapTo(mutableSetOf("manifest.json")) { "assets/$it" })
            require(spec.locale == null || spec.locale in setOf("", "en", "zh-CN"))
            spec.models.validate()
            for ((name, expected) in spec.assets) {
                val src = File(staging, name)
                require(digest(src) == expected && (!name.endsWith(".font") || name == "$expected.font"))
                if (name.endsWith(".font")) android.graphics.fonts.Font.Builder(src).build()
                else if (spriteFile.matches(name)) {
                    require(spec.version >= 4 && name == "$expected.sprite")
                    decodeSprite(src).bitmap.recycle()
                }
                else {
                    require(spec.version >= 3 || src.extension == "png")
                    val probe = probeWallpaper(src)
                    try {
                        require(probe.format == src.extension)
                        if (src.extension != "png") require(name.substringBefore('.') == expected.take(32))
                    } finally { probe.bitmap.recycle() }
                }
                val target = path(name)
                if (target.exists()) { require(digest(target) == expected); continue }
                check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                Files.move(src.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                installed.add(target)
            }
            withContext(NonCancellable) {
                settings.restoreValues(spec.settings, Json.encodeToString(spec.models), spec.locale,
                    spec.effects?.let { Json.encodeToString(it) }, spec.associations?.let { Json.encodeToString(it) },
                    user?.let { Json.encodeToString(it) })
                committed = true
                applyPending()
                images.cleanInactive(previousAssets)
            }
        } finally {
            if (!committed) installed.forEach(File::delete)
            staging.deleteRecursively()
        }
    } }

    private suspend fun InputStream.copyBoundedTo(output: OutputStream, limit: Long): Long {
        val coroutine = currentCoroutineContext()
        val buffer = ByteArray(65536)
        var total = 0L
        while (true) {
            coroutine.ensureActive()
            val count = read(buffer)
            if (count < 0) return total
            total += count
            require(total <= limit)
            output.write(buffer, 0, count)
        }
    }

    suspend fun recover() = withContext(Dispatchers.IO) {
        operation.withLock { applyPending() }
        library.recover()
        removeRetiredLyricIndex(context)
    }
    private suspend fun applyPending() {
        settings.pendingProfiles()?.let {
            models.restorePublic(Json.decodeFromString<ProfileSettings>(it))
            settings.pendingEffects()?.let { saved -> effects.restoreSettings(Json.decodeFromString(saved)) }
            settings.pendingLocale()?.let { locale ->
                withContext(Dispatchers.Main.immediate) {
                    val target = androidx.core.os.LocaleListCompat.forLanguageTags(locale)
                    if (androidx.appcompat.app.AppCompatDelegate.getApplicationLocales() != target)
                        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(target)
                }
            }
            settings.pendingInfo()?.let { saved -> info.restore(Json.decodeFromString<InfoBackup>(saved)) }
            settings.pendingUserPreferences()?.let { encoded ->
                val prefs = Json.decodeFromString<UserPreferences>(encoded).currentTasks()
                models.prompts.restore(prefs.prompts)
                prefs.accounting?.let { settings -> models.meter.update { settings } }
                context.sempliceGraph.languages.choose(null, prefs.songLanguage)
                if (prefs.plugins.isNotEmpty()) context.sempliceGraph.scripts.store.restorePreferences(prefs.plugins)
            }
            settings.finishRestore()
        }
    }
}
