package app.semplice.player.script

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.semplice.player.sempliceGraph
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

// Only revisions previously distributed in the player follow its update channel.
// Retain old digests so users can skip several player releases.
internal data class BundledRelease(val version: String, val previous: Set<String> = emptySet())

internal val BUNDLED_RELEASES = mapOf(
    "ai-library" to BundledRelease("1.0.5", setOf("9883d33625089538b5f40d951d61c73836af8710ef34f9e39c2037bb79594211", "e2e2ae827142ef147828015a073de31a733b3ac5651a7146b6f2f6b8f514e21a", "c9cd03e22ba1c82fcbe79136718e873139e2d2c910f7135c25e94f9e121e78c5", "30acde3f329cf0e73db66cda5972c60f8680f2e298b74952463e0024e6f76ef8", "ec424cf66ef304e57a7390ced14962e3eb29d8fa49e33328999d0ae9ba113545")),
    "batch-workspace" to BundledRelease("1.0.4", setOf("54c3f06efd0656851eb752bb93e7e7c0e709e16b79b01ef8753d3dccab8d0952", "c9bb37247a01d60838b494ee86e0a9f116ecfcd1e1cc5e0a9a30f478a72aa6fc", "b7beba88d6564b999aa7110f0e1055283fcc2fd9473c0580061279983b847827", "6f1a844f70756bef385d196470f72f1fe39fb896346214eee29a7738922c48d2")),
    "listening-statistics" to BundledRelease("1.0.3", setOf("ef1ecc6489d9f9ae21c2756a565afaddb8e262a87636882c689520a9d85f2c65", "d006dc4f6ca6201f1aef51716c1cb94e1db8f66f4a6e7a346c41ec48860216fa", "995723ab60585f8da89ece7b7e1d1ffe6f9ef948ce93092cd11707ce01b7f5c9")),
    "ai-statistics" to BundledRelease("1.0.2", setOf("bc005bb8f2ba510d8ce6be6ec40a875dbc30c7e0e10513f249f5e1a7c2cc5e23", "9607f7be59c885010f49dda01252c0a2e67d0f0d9ff803e514bf68b2a79bb79f")),
    "library-health" to BundledRelease("1.0.0"),
)
internal const val RETIRED_PLUGIN_ID = "music-database"
internal val BUNDLED_PLUGIN_IDS = BUNDLED_RELEASES.keys
internal val PluginManifest.bundledUi: Boolean
    get() = id in BUNDLED_PLUGIN_IDS && (version == BUNDLED_RELEASES[id]?.version ||
        id != "library-health" && version in setOf("1.0.0", "1.0.1", "1.0.2") ||
        id == "ai-library" && version in setOf("1.0.3", "1.0.4") ||
        id == "batch-workspace" && version == "1.0.3")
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
    val pinned: Boolean = false,
    val releasePage: String? = null,
) {
    // An enabled default is visible in Explore before it can run or accept calls.
    val retired: Boolean get() = manifest.id == RETIRED_PLUGIN_ID
    val readyToRun: Boolean get() = enabled && !pendingReview && !retired

    // The batch workspace passes a full track to each processing provider.
    val availableToBatch: Boolean get() = readyToRun &&
        (manifest.id !in BATCH_PROVIDERS || "library" in permissions) &&
        (manifest.id != "ai-library" || !manifest.bundledUi || "ai" in permissions)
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
    val pinned: Boolean = false,
    val releasePage: String? = null,
) {
    fun view() = InstalledPlugin(current.manifest, current.signed, current.digest, current.grants,
        enabled, previous != null, error, current.pendingReview, pinned, releasePage)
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
 * Only recognized bundled revisions can follow APK updates. The atomic install record selects executable
 * bytes. Package paths derive solely from checked IDs and hashes. A cancelled or failed update
 * cannot partially replace a working installation.
 */
internal class PackageStore internal constructor(
    private val root: File,
    private val key: String,
    private val resolver: ContentResolver? = null,
    private val bundledAssets: ((String) -> InputStream)? = null,
    private val releases: Map<String, BundledRelease> = BUNDLED_RELEASES,
    private val clearHostData: suspend (String) -> Unit = {},
) {
    constructor(context: Context) : this(context.noBackupFilesDir.resolve("extensions-v1"),
        PLUGIN_PUBLIC_KEY, context.contentResolver, context.assets::open, clearHostData = { id ->
            when (id) {
                "library-health" -> context.sempliceGraph.health.clear()
                "listening-statistics" -> context.sempliceGraph.insights.hourly(false, clear = true)
                "ai-library" -> context.sempliceGraph.scripts.clearCatalog()
                "batch-workspace" -> with(context.sempliceGraph.db) {
                    withTransaction { features().clearSteps(); features().clearTasks() }
                }
            }
        })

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
                    require(file.length() in 1..(512L * 1024))
                    val decoded = Json.decodeFromString<Install>(file.readText())
                    val value = decoded.copy(releasePage = decoded.releasePage?.let {
                        runCatching { releasePage(it) }.getOrNull()
                    })
                    val current = value.current.takeIf { validRevision(dir, it) }
                    val prior = value.previous?.takeIf { validRevision(dir, it) }
                    when {
                        current != null -> value.copy(previous = prior)
                        prior != null -> Install(prior.copy(grants = prior.grants.intersect(value.current.grants)),
                            enabled = false, error = "recovered")
                        else -> null
                    }
                }.getOrNull() ?: continue
                // Keep the signed package and local settings so the user controls uninstallation.
                val record = if (dir.name == RETIRED_PLUGIN_ID) restored.copy(
                    enabled = false, pinned = false, releasePage = null, error = null,
                    current = restored.current.copy(grants = emptySet(), pendingReview = false)
                ) else restored
                if (record.error == "recovered" || record != restored)
                    runCatching { file.replaceAtomically(Json.encodeToString(record).encodeToByteArray()) }
                index[dir.name] = record
                prune(dir, record)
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

    private fun bundledPackage(id: String, open: (String) -> InputStream): PackagePreview {
        val version = releases.getValue(id).version
        val name = "$id-$version.zip"
        val checksums = open("plugins/SHA256SUMS").use { it.bounded(4096) }.decodeToString(throwOnInvalidSequence = true)
        val digest = checksums.lineSequence().single { it.endsWith("  $name") }.removeSuffix("  $name")
        val bytes = open("plugins/$name").use { it.bounded(MAX_PACKAGE_BYTES) }
        require(bytes.packageDigest() == digest) { "digest" }
        val parsed = parseTemporary(bytes)
        require(parsed.signed && parsed.manifest.id == id && parsed.manifest.version == version) { "signature" }
        return PackagePreview(parsed.manifest, true, digest, bytes)
    }

    suspend fun previewBundled(id: String): PackagePreview = locked {
        require(id in releases && id !in index) { "changed" }
        bundledPackage(id, requireNotNull(bundledAssets))
    }

    // The original empty .seen file still means "do not reinstall". Recording the
    // last offered version separately from the active revision also honors rollback.
    private fun installDefaults(open: (String) -> InputStream) {
        for ((id, release) in releases) {
            val marker = bundledMarker(id)
            try {
                val old = index[id]?.current
                if (old == null) {
                    val path = dir(id)
                    if (marker.isFile) continue
                    if (path.resolve(STATE).exists() || path.resolve(VALUES).exists()) {
                        marker.createNewFile()
                        continue
                    }
                } else {
                    if (!old.signed || old.digest !in release.previous ||
                        comparePluginVersions(release.version, old.manifest.version) <= 0 ||
                        index[id]?.error == "recovered" ||
                        (marker.isFile && marker.readText() == release.version)) continue
                }
                val pkg = bundledPackage(id, open)
                val manifest = pkg.manifest
                val expanded = old != null && !old.manifest.domains.containsAll(manifest.domains)
                val grants = old?.grants.orEmpty().intersect(manifest.permissions.toSet())
                    .let { if (expanded) it - "network" else it }
                val review = old == null || old.pendingReview || expanded ||
                    !old.manifest.permissions.containsAll(manifest.permissions)
                savePackage(Revision(manifest, true, pkg.digest, grants, review), pkg.bytes)
                marker.replaceAtomically(release.version.encodeToByteArray())
            } catch (_: Exception) {
                // Unchanged records remain usable. Retry this ID on the next start.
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

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.IO) {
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
        require(id != RETIRED_PLUGIN_ID) { "retired" }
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

    suspend fun displayName(uri: Uri): String = resolver?.importLabel(uri).orEmpty()

    suspend fun preview(uri: Uri, inferType: Boolean = false): PackagePreview =
        preview(requireNotNull(resolver) { "uri" }.importBytes(uri, inferType))

    suspend fun preview(url: String): PackagePreview = preview(downloadPackage(url))

    internal suspend fun preview(bytes: ByteArray): PackagePreview = withContext(Dispatchers.IO) {
        awaitReady()
        require(bytes.size in 1..MAX_PACKAGE_BYTES) { "size" }
        val snapshot = bytes.copyOf()
        require(!snapshot.copyOfRange(0, minOf(snapshot.size, 512)).decodeToString().trimStart().startsWith("<")) { "webpage" }
        val parsed = parseTemporary(snapshot)
        require(parsed.manifest.id != RETIRED_PLUGIN_ID) { "retired" }
        val preview = PackagePreview(parsed.manifest, parsed.signed, snapshot.packageDigest(), snapshot)
        gate.withLock { if (index[preview.manifest.id]?.current?.digest != preview.digest) checkUpdate(preview) }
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
        require(preview.manifest.id != RETIRED_PLUGIN_ID) { "retired" }
        val old = index[preview.manifest.id]?.current ?: return
        require(!old.signed || preview.signed) { "signature" }
        val comparison = comparePluginVersions(preview.manifest.version, old.manifest.version)
        require(comparison != 0) { if (old.digest == preview.digest) "installed" else "conflict" }
        require(comparison > 0) { "version" }
    }

    suspend fun install(preview: PackagePreview, granted: Set<String>, validate: suspend (String) -> Unit = {}) {
        awaitReady()
        val current = installed.value.firstOrNull { it.manifest.id == preview.manifest.id }
        installReviewed(preview, granted, current, validate)
    }

    suspend fun installReviewed(
        preview: PackagePreview,
        granted: Set<String>,
        expected: InstalledPlugin?,
        validate: suspend (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        awaitReady()
        val bytes = preview.bytes.copyOf()
        val grants = granted.toSet()
        require(bytes.packageDigest() == preview.digest) { "changed" }
        val record = parseTemporary(bytes)
        require(record.manifest == preview.manifest && record.signed == preview.signed) { "changed" }
        require(record.manifest.permissions.containsAll(grants)) { "permissions" }
        require(record.manifest.id != RETIRED_PLUGIN_ID) { "retired" }
        validate(record.source)
        currentCoroutineContext().ensureActive()
        gate.withLock {
            // Revocation, removal or a different package arriving during review invalidates consent.
            val current = index[preview.manifest.id]?.view()
            require(current?.copy(lastError = null) == expected?.copy(lastError = null)) { "changed" }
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
            enabled = old?.enabled ?: true, pinned = old?.pinned ?: false, releasePage = old?.releasePage))
    }

    suspend fun pin(id: String, pinned: Boolean) = locked {
        val record = requireNotNull(index[id])
        commit(id, record.copy(pinned = pinned))
    }

    suspend fun setReleasePage(id: String, digest: String, url: String) = locked {
        val record = requireNotNull(index[id])
        require(id !in BUNDLED_PLUGIN_IDS && record.current.digest == digest) { "changed" }
        commit(id, record.copy(releasePage = releasePage(url)))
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
        releases[id]?.let { bundledMarker(id).replaceAtomically(it.version.encodeToByteArray()) }
        val shared = prior.grants.intersect(record.current.grants)
        val grants = if (record.current.manifest.domains.containsAll(prior.manifest.domains)) shared else shared - "network"
        commit(id, Install(prior.copy(grants = grants), enabled = record.enabled,
            pinned = record.pinned, releasePage = record.releasePage))
    }

    suspend fun remove(id: String, clearData: Boolean) = locked {
        val path = dir(id)
        if (clearData) clearHostData(id)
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
        if (!file.exists()) return emptyMap()
        require(file.length() in 1..MAX_STORAGE.toLong()) { "size" }
        return Json.decodeFromString<Map<String, String>>(file.readText())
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

    suspend fun exportPreferences(): List<PortablePluginSettings> = locked {
        index.mapNotNull { (id, record) ->
            val current = record.current
            if (!current.signed || !current.manifest.bundledUi) return@mapNotNull null
            val stored = values(current.settings(dir(id)))
            PortablePluginSettings(id, current.digest, record.pinned, portableValues(id, stored))
        }
    }

    suspend fun restorePreferences(entries: List<PortablePluginSettings>) = locked {
        validatePluginSettings(entries)
        for (entry in entries) {
            val record = index[entry.id] ?: continue
            val current = record.current
            if (!current.signed || !current.manifest.bundledUi) continue
            // Settings migrate forward from a recognized earlier built-in. Never install code.
            if (entry.digest != current.digest &&
                entry.digest !in releases[entry.id]?.previous.orEmpty()) continue
            val file = current.settings(dir(entry.id))
            val merged = values(file) + entry.preferences
            val encoded = Json.encodeToString(merged).encodeToByteArray()
            if (merged.size > 512 || encoded.size > MAX_STORAGE) continue
            if (entry.preferences.isNotEmpty()) file.replaceAtomically(encoded)
            if (record.pinned != entry.pinned) commit(entry.id, record.copy(pinned = entry.pinned))
        }
    }

    suspend fun clearData(id: String) = locked {
        clearHostData(id)
        dir(id).listFiles().orEmpty().filter { it.name == VALUES || it.extension == "kv" }
            .forEach { Files.deleteIfExists(it.toPath()) }
    }
}
