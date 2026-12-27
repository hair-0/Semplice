package app.semplice.player.script

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val BUNDLED_PLUGIN_IDS = setOf("ai-library", "batch-workspace", "listening-statistics", "ai-statistics")
internal const val BUNDLED_PLUGIN_VERSION = "1.0.0"
internal val BATCH_PROVIDERS = setOf("online-lyrics", "ai-library")

internal class PackagePreview internal constructor(
    val manifest: PluginManifest,
    val signed: Boolean,
    val digest: String,
    internal val bytes: ByteArray,
)

internal data class InstalledPlugin(
    val manifest: PluginManifest,
    val signed: Boolean,
    val digest: String,
    val permissions: Set<String>,
    val enabled: Boolean,
    val canRollback: Boolean,
    val lastError: String?,
    val pendingReview: Boolean = false,
) {
    // An enabled default is visible in Explore before it can run or accept calls.
    val readyToRun: Boolean get() = enabled && !pendingReview

    // The batch workspace passes a full track to each processing provider.
    val availableToBatch: Boolean get() = readyToRun &&
        (manifest.id !in BATCH_PROVIDERS || "library" in permissions) &&
        (manifest.id != "ai-library" || manifest.version != BUNDLED_PLUGIN_VERSION || "ai" in permissions)
}

@Serializable
private data class Revision(
    val manifest: PluginManifest,
    val signed: Boolean,
    val digest: String,
    val grants: Set<String>,
    val pendingReview: Boolean = false,
)

@Serializable
private data class Install(
    val current: Revision,
    val previous: Revision? = null,
    val enabled: Boolean = true,
    val error: String? = null,
) {
    fun view() = InstalledPlugin(current.manifest, current.signed, current.digest, current.grants,
        enabled, previous != null, error, current.pendingReview)
}

private fun File.replaceAtomically(bytes: ByteArray) {
    val temp = File.createTempFile("save-", ".tmp", parentFile)
    try {
        FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

private const val VALUES = "values.json"
private const val STATE = "install.json"
private const val MAX_STORAGE = 1024 * 1024
private val digestPattern = Regex("[0-9a-f]{64}")

private fun File.matchesPackage(digest: String): Boolean {
    if (!isFile || length() !in 1..MAX_PACKAGE_BYTES.toLong()) return false
    val hash = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(32768)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
    }
    return hash.digest().toHexString() == digest
}

/**
 * APK defaults never replace an installation. Only the atomic install record selects executable
 * bytes. Package paths derive solely from checked IDs and hashes. A cancelled or failed update
 * cannot partially replace a working installation.
 */
internal class PackageStore internal constructor(
    private val root: File,
    private val key: String,
    private val resolver: ContentResolver? = null,
    private val bundledAssets: ((String) -> InputStream)? = null,
) {
    constructor(context: Context) : this(context.noBackupFilesDir.resolve("extensions-v1"),
        PLUGIN_PUBLIC_KEY, context.contentResolver, context.assets::open)

    private val gate = Mutex()
    private val index = linkedMapOf<String, Install>()
    private val state = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val installed: StateFlow<List<InstalledPlugin>> = state.asStateFlow()

    private val startup = CoroutineScope(Dispatchers.IO).async {
        check(root.isDirectory || root.mkdirs())
        for (dir in root.listFiles().orEmpty().sortedBy { it.name }) {
            if (dir.isFile && dir.name.endsWith(".tmp")) { dir.delete(); continue }
            if (!dir.isDirectory || !validPluginId(dir.name)) continue
            val file = dir.resolve(STATE)
            if (file.isFile) {
                // One damaged extension must not prevent restoration of all other entries.
                val restored = runCatching {
                    val value = Json.decodeFromString<Install>(file.readText())
                    val current = value.current.takeIf { validRevision(dir, it) }
                    val prior = value.previous?.takeIf { validRevision(dir, it) }
                    when {
                        current != null -> value.copy(previous = prior)
                        prior != null -> Install(prior.copy(grants = prior.grants.intersect(value.current.grants)),
                            enabled = false, error = "recovered")
                        else -> null
                    }
                }.getOrNull() ?: continue
                if (restored.error == "recovered") file.replaceAtomically(Json.encodeToString(restored).encodeToByteArray())
                index[dir.name] = restored
                prune(dir, restored)
            } else {
                prune(dir, null)
            }
        }
        bundledAssets?.let(::installDefaults)
        publish()
    }

    suspend fun awaitReady() { startup.await() }

    // A leading dot keeps these files outside the namespace of valid plugin IDs.
    private fun bundledMarker(id: String) = root.resolve(".bundled-$id.seen")

    // Run after restoration and before the first publication. Public install/preview wait on
    // this very coroutine. No script runs during startup or before the user reviews access.
    private fun installDefaults(open: (String) -> InputStream) {
        val checksums by lazy {
            open("plugins/SHA256SUMS").use { it.bounded(4096) }.decodeToString(throwOnInvalidSequence = true).lines()
        }
        for (id in BUNDLED_PLUGIN_IDS) {
            val marker = bundledMarker(id)
            if (marker.isFile) continue
            try {
                val path = dir(id)
                // Preserve even a damaged install record or an uninstall that retained settings.
                if (!path.resolve(STATE).exists() && !path.resolve(VALUES).exists()) {
                    val name = "$id-$BUNDLED_PLUGIN_VERSION.zip"
                    val digest = checksums.single { it.endsWith("  $name") }.removeSuffix("  $name")
                    val bytes = open("plugins/$name").use { it.bounded(MAX_PACKAGE_BYTES) }
                    require(bytes.packageDigest() == digest) { "digest" }
                    val parsed = parseTemporary(bytes)
                    require(parsed.signed && parsed.manifest.id == id && parsed.manifest.version == BUNDLED_PLUGIN_VERSION)
                    val revision = Revision(parsed.manifest, true, digest, emptySet(), pendingReview = true)
                    savePackage(revision, bytes)
                }
                marker.createNewFile()
            } catch (_: Exception) {
                // Leave this ID unmarked for retry. Other defaults and user installs still load.
            }
        }
    }

    private fun validRevision(dir: File, revision: Revision): Boolean = runCatching {
        val pkg = revision.file(dir)
        if (!pkg.matchesPackage(revision.digest)) return false
        val parsed = parsePackage(pkg, key)
        parsed.manifest.id == dir.name && parsed.manifest == revision.manifest &&
            parsed.signed == revision.signed && parsed.manifest.permissions.containsAll(revision.grants)
    }.getOrDefault(false)

    private fun Revision.file(dir: File): File {
        require(digestPattern.matches(digest))
        return dir.resolve("$digest.pkg")
    }

    private fun Revision.settings(dir: File): File {
        require(digestPattern.matches(digest))
        return dir.resolve("$digest.kv")
    }

    private fun prune(dir: File, keep: Install?) {
        val protected = listOfNotNull(keep?.current, keep?.previous).flatMap { listOf(it.file(dir), it.settings(dir)) }
        dir.listFiles()?.forEach { file ->
            if (file !in protected && (file.extension in setOf("pkg", "kv", "tmp") ||
                    keep != null && file.name == VALUES)) file.delete()
        }
    }

    private fun publish() { state.value = index.values.map { it.view() } }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        awaitReady()
        gate.withLock { block() }
    }

    private fun dir(id: String): File {
        require(validPluginId(id)) { "id" }
        return root.resolve(id)
    }

    private fun saveRecord(id: String, next: Install) {
        val path = dir(id)
        path.resolve(STATE).replaceAtomically(Json.encodeToString(next).encodeToByteArray())
        index[id] = next
        prune(path, next)
    }

    private fun commit(id: String, next: Install) {
        saveRecord(id, next)
        publish()
    }

    fun granted(id: String): Set<String> =
        installed.value.firstOrNull { it.manifest.id == id }?.permissions.orEmpty()

    // Bind every call to the version that originated it, including callbacks after a suspension.
    fun allowed(id: String, digest: String, permission: String? = null): Boolean {
        val snapshot = installed.value
        val current = snapshot.firstOrNull { it.manifest.id == id } ?: return false
        if (current.digest != digest || !current.readyToRun ||
            permission != null && permission !in current.permissions) return false
        if (current.manifest.dependencies.isEmpty()) return true
        val byId = snapshot.associateBy { it.manifest.id }
        val done = hashSetOf<String>()
        val checking = hashSetOf<String>()
        fun ready(plugin: InstalledPlugin): Boolean {
            val name = plugin.manifest.id
            if (name in done) return true
            if (!checking.add(name)) return false
            for ((target, range) in plugin.manifest.dependencies) {
                val dependency = byId[target] ?: return false
                if (!dependency.readyToRun ||
                    !pluginVersionMatches(dependency.manifest.version, range) || !ready(dependency)) return false
            }
            checking.remove(name)
            done.add(name)
            return true
        }
        return ready(current)
    }

    suspend fun preview(uri: Uri): PackagePreview = withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "uri" }
        val bytes = requireNotNull(resolver?.openInputStream(uri)).use { it.bounded(MAX_PACKAGE_BYTES) }
        preview(bytes)
    }

    suspend fun preview(url: String): PackagePreview = preview(downloadPackage(url))

    internal suspend fun preview(bytes: ByteArray): PackagePreview = withContext(Dispatchers.IO) {
        awaitReady()
        require(bytes.size in 1..MAX_PACKAGE_BYTES) { "size" }
        val snapshot = bytes.copyOf()
        val parsed = parseTemporary(snapshot)
        val preview = PackagePreview(parsed.manifest, parsed.signed, snapshot.packageDigest(), snapshot)
        gate.withLock { checkUpdate(preview) }
        preview
    }

    private fun parseTemporary(bytes: ByteArray): ParsedPlugin {
        val file = File.createTempFile("preview-", ".tmp", root)
        return try {
            file.writeBytes(bytes)
            parsePackage(file, key)
        } finally { file.delete() }
    }

    private fun checkUpdate(preview: PackagePreview) {
        val old = index[preview.manifest.id]?.current ?: return
        require(!old.signed || preview.signed) { "signature" }
        require(comparePluginVersions(preview.manifest.version, old.manifest.version) > 0) { "version" }
    }

    suspend fun install(preview: PackagePreview, granted: Set<String>, validate: suspend (String) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            awaitReady()
            val bytes = preview.bytes.copyOf()
            val grants = granted.toSet()
            require(bytes.packageDigest() == preview.digest) { "changed" }
            val record = parseTemporary(bytes)
            require(record.manifest == preview.manifest && record.signed == preview.signed) { "changed" }
            require(record.manifest.permissions.containsAll(grants)) { "permissions" }
            validate(record.source)
            currentCoroutineContext().ensureActive()
            gate.withLock {
                checkUpdate(preview)
                savePackage(Revision(record.manifest, record.signed, preview.digest, grants), bytes)
                publish()
            }
        }

    private fun savePackage(revision: Revision, bytes: ByteArray) {
        val id = revision.manifest.id
        val old = index[id]
        require(old != null || index.size < 128) { "count" }
        val path = dir(id)
        check(path.isDirectory || path.mkdirs())
        revision.file(path).replaceAtomically(bytes)
        // Copy settings into the new revision before switching the pointer. The previous
        // copy is kept intact in case a newer script changes its settings schema.
        val prior = old?.current?.settings(path) ?: path.resolve(VALUES)
        if (prior.exists()) revision.settings(path).replaceAtomically(prior.readBytes())
        else Files.deleteIfExists(revision.settings(path).toPath())
        // A transition to a signed distribution must not be reversible to arbitrary code.
        saveRecord(id, Install(revision, old?.current?.takeIf { it.signed == revision.signed },
            enabled = old?.enabled ?: true))
    }

    suspend fun enable(id: String, enabled: Boolean) = locked {
        val record = requireNotNull(index[id])
        commit(id, record.copy(enabled = enabled))
    }

    suspend fun permissions(id: String, granted: Set<String>, digest: String? = null) = locked {
        val record = requireNotNull(index[id])
        require(digest == null || record.current.digest == digest) { "changed" }
        val grants = granted.toSet()
        require(record.current.manifest.permissions.containsAll(grants)) { "permissions" }
        commit(id, record.copy(current = record.current.copy(grants = grants, pendingReview = false)))
    }

    suspend fun error(id: String, digest: String, message: String?) = locked {
        val record = index[id]
        val code = message?.take(160)
        if (record != null && record.current.digest == digest && record.error != code)
            commit(id, record.copy(error = code))
    }

    suspend fun rollback(id: String) = locked {
        val record = requireNotNull(index[id])
        val prior = requireNotNull(record.previous)
        require(validRevision(dir(id), prior) && record.current.signed == prior.signed) { "damaged" }
        // Revoked permissions must stay revoked when an older version is restored.
        commit(id, Install(prior.copy(grants = prior.grants.intersect(record.current.grants)), enabled = record.enabled))
    }

    suspend fun remove(id: String, clearData: Boolean) = locked {
        val path = dir(id)
        val active = index[id]?.current?.settings(path)
        // A manual install can follow a failed attempt to read this bundled package.
        if (id in BUNDLED_PLUGIN_IDS && active != null) bundledMarker(id).createNewFile()
        if (!clearData && active?.isFile == true) path.resolve(VALUES).replaceAtomically(active.readBytes())
        else if (clearData || active != null) Files.deleteIfExists(path.resolve(VALUES).toPath())
        Files.deleteIfExists(path.resolve(STATE).toPath())
        index.remove(id)
        publish()
        prune(path, null)
        if (path.list().isNullOrEmpty()) path.delete()
        Unit
    }

    private fun current(id: String, digest: String?, access: String? = null): Revision {
        val revision = requireNotNull(index[id]).current
        require(allowed(id, digest ?: revision.digest, access)) { "disabled" }
        return revision
    }

    // The hash binds this read to the exact bytes already verified at installation and startup.
    // Avoid repeatedly expanding every asset or verifying an ECDSA signature during playback.
    private fun readEntry(id: String, revision: Revision, name: String): ByteArray {
        val file = revision.file(dir(id))
        require(file.matchesPackage(revision.digest)) { "damaged" }
        val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        if (!zip) {
            require(name == revision.manifest.entry) { "asset" }
            return file.readBytes()
        }
        return ZipFile(file).use { archive ->
            val entry = requireNotNull(archive.getEntry(name)) { "asset" }
            require(!entry.isDirectory && entry.name == name && name != "signature.der") { "asset" }
            archive.getInputStream(entry).use { it.bounded(entry.size.toInt()) }
        }
    }

    suspend fun source(id: String, digest: String? = null): String = locked {
        val revision = current(id, digest)
        readEntry(id, revision, revision.manifest.entry).decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    }

    suspend fun asset(id: String, path: String, digest: String? = null): ByteArray = locked {
        val revision = requireNotNull(index[id]).current
        require(digest == null || digest == revision.digest) { "changed" }
        // The settings page still needs the manifest icon for disabled or incomplete plugins.
        require(path == revision.manifest.icon || allowed(id, revision.digest)) { "disabled" }
        readEntry(id, revision, path)
    }

    private fun values(file: File): Map<String, String> {
        return if (!file.exists()) emptyMap() else Json.decodeFromString<Map<String, String>>(file.readText())
    }

    suspend fun readValue(id: String, key: String, digest: String? = null): String? = locked {
        values(current(id, digest, "storage").settings(dir(id)))[key]
    }

    suspend fun writeValue(id: String, key: String, value: String?, digest: String? = null) = locked {
        val file = current(id, digest, "storage").settings(dir(id))
        require(key.length in 1..160 && (value == null || value.length <= MAX_STORAGE)) { "size" }
        val map = values(file).toMutableMap()
        if (value == null) map.remove(key) else map[key] = value
        val encoded = Json.encodeToString(map).encodeToByteArray()
        require(map.size <= 512 && encoded.size <= MAX_STORAGE) { "size" }
        file.replaceAtomically(encoded)
    }

    suspend fun clearData(id: String) = locked {
        dir(id).listFiles().orEmpty().filter { it.name == VALUES || it.extension == "kv" }
            .forEach { Files.deleteIfExists(it.toPath()) }
    }
}
