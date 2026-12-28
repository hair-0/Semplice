package app.semplice.player.script

import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_PACKAGE_BYTES = 8 * 1024 * 1024
private const val MAX_EXPANDED = 16 * 1024 * 1024
private const val MAX_ENTRY = 4 * 1024 * 1024
private const val MAX_MANIFEST = 64 * 1024
private const val HEADER = "// @semplice "
private const val SIGNATURE = "signature.der"

@Serializable
internal data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val apiVersion: String,
    val entry: String = "index.js",
    val icon: String? = null,
    val capabilities: List<String>,
    val permissions: List<String>,
    val dependencies: Map<String, String> = emptyMap(),
    val domains: List<String> = emptyList(),
    val nameEn: String? = null,
    val descriptionEn: String? = null,
)

private val officialIds = setOf(
    "bilibili", "youtube", "online-lyrics", RETIRED_PLUGIN_ID, "ai-library",
    "batch-workspace", "listening-statistics", "ai-statistics", "library-health",
)
private val knownPermissions = setOf(
    "network", "storage", "player", "library", "lyrics", "downloads", "ai", "statistics", "events",
)
private val idPattern = Regex("[a-z][a-z0-9]*(?:[._-][a-z0-9]+)*")
private val capability = Regex("[A-Za-z][A-Za-z0-9._-]{0,63}")
private val pathSegment = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,95}")
private val extensions = setOf("js", "json", "png", "webp", "jpg", "jpeg", "txt", "md")
private val versionPattern = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")

internal fun validPluginId(id: String) = id.length in 1..96 && idPattern.matches(id)

internal fun comparePluginVersions(a: String, b: String): Int {
    require(versionPattern.matches(a) && versionPattern.matches(b)) { "version" }
    val left = a.split('.')
    val right = b.split('.')
    for (i in 0..2) {
        val order = left[i].toInt().compareTo(right[i].toInt())
        if (order != 0) return order
    }
    return 0
}

internal fun pluginVersionMatches(version: String, range: String): Boolean {
    val lower = range.removePrefix("^")
    if (!versionPattern.matches(version) || !versionPattern.matches(lower)) return false
    if (!range.startsWith('^')) return lower == version
    val parts = lower.split('.')
    val same = when {
        parts[0] != "0" -> 1
        parts[1] != "0" -> 2
        else -> 3
    }
    return version.split('.').take(same) == parts.take(same) && comparePluginVersions(version, lower) >= 0
}

private fun safePath(path: String) = path.length in 1..192 && path.split('/').let { parts ->
    parts.size <= 8 && parts.all { it.matches(pathSegment) }
}
private fun validText(value: String, limit: Int) = value.isNotBlank() && value.length <= limit &&
    value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

private fun PluginManifest.validate(signed: Boolean) {
    require(validPluginId(id) && validText(name, 120) && validText(author, 120) && validText(description, 1000)) { "metadata" }
    require(nameEn?.let { validText(it, 120) } != false && descriptionEn?.let { validText(it, 1000) } != false) { "metadata" }
    require(version.matches(versionPattern)) { "version" }
    require(pluginVersionMatches("1.0.0", apiVersion)) { "api" }
    require(signed || id !in officialIds) { "signature" }
    require(capabilities.size in 1..64 && capabilities.all(capability::matches) && capabilities.distinct() == capabilities) { "capabilities" }
    require(this.permissions.all { it in knownPermissions } && this.permissions.distinct() == this.permissions) { "permissions" }
    require(domains.size <= 128 && domains.all(::validDomainPattern) && domains.distinct() == domains) { "domains" }
    require(dependencies.size <= 32 && dependencies.all { (key, range) ->
        key != id && validPluginId(key) && versionPattern.matches(range.removePrefix("^"))
    }) { "dependencies" }
    require(safePath(entry) && entry.endsWith(".js")) { "entry" }
    require(icon == null || safePath(icon) && icon.substringAfterLast('.') in setOf("png", "webp", "jpg", "jpeg")) { "icon" }
}

internal fun ByteArray.packageDigest(): String =
    MessageDigest.getInstance("SHA-256").digest(this).toHexString()

internal class ParsedPlugin(val manifest: PluginManifest, val signed: Boolean, val source: String)

// Parse and hash the same entries the runtime reads. Paths in an archive are never materialized on disk.
internal fun parsePackage(file: File, key: String): ParsedPlugin {
    require(file.length() in 1..MAX_PACKAGE_BYTES.toLong()) { "size" }
    val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
    if (!zip) {
        require(file.length() <= MAX_ENTRY) { "size" }
        val source = file.readBytes().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        val header = source.lineSequence().first()
        require(header.length <= MAX_MANIFEST && header.startsWith(HEADER)) { "header" }
        val manifest = Json.decodeFromString<PluginManifest>(header.removePrefix(HEADER))
        manifest.validate(false)
        require(manifest.entry == "index.js" && manifest.icon == null && '\u0000' !in source) { "entry" }
        return ParsedPlugin(manifest, false, source)
    }

    return ZipFile(file).use { archive ->
        require(archive.getEntry("manifest.json") != null) { "source_zip" }
        require(archive.size() in 1..128) { "count" }
        val names = mutableSetOf<String>()
        val hashes = sortedMapOf<String, String>()
        var signature: ByteArray? = null
        var size = 0
        var manifest: PluginManifest? = null
        var source: String? = null
        // Read the manifest first so large resources never need retaining alongside the script.
        val entries = archive.entries().asSequence().sortedBy { it.name != "manifest.json" }
        for (entry in entries) {
            val path = entry.name.removeSuffix("/")
            require(safePath(path) && names.add(path.lowercase())) { "path" }
            if (entry.isDirectory) {
                require(entry.size == 0L) { "directory" }
                continue
            }
            require(path == SIGNATURE || path.substringAfterLast('.', "") in extensions) { "file" }
            val max = when (path) {
                SIGNATURE -> 128
                "manifest.json" -> MAX_MANIFEST
                else -> MAX_ENTRY
            }
            require(entry.size in 0..minOf(max, MAX_EXPANDED - size).toLong()) { "size" }
            val crc = CRC32()
            val content = CheckedInputStream(archive.getInputStream(entry), crc).use { it.bounded(entry.size.toInt()) }
            require(content.size.toLong() == entry.size && crc.value == entry.crc) { "crc" }
            size += content.size
            if (path == SIGNATURE) {
                signature = content
                continue
            }
            hashes[path] = content.packageDigest()
            if (path == "manifest.json") {
                manifest = Json.decodeFromString<PluginManifest>(content.decodeToString(throwOnInvalidSequence = true))
            }
            if (path == manifest?.entry) source = content.decodeToString(throwOnInvalidSequence = true)
        }
        val spec = requireNotNull(manifest) { "manifest" }
        val script = requireNotNull(source) { "entry" }
        require(script.isNotBlank() && '\u0000' !in script) { "entry" }
        val proof = signature
        spec.validate(proof != null)
        require(spec.icon == null || spec.icon in hashes) { "icon" }
        if (proof != null) {
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key)))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            for ((name, hash) in hashes) verifier.update("$hash  $name\n".encodeToByteArray())
            require(runCatching { verifier.verify(proof) }.getOrDefault(false)) { "signature" }
        }
        ParsedPlugin(spec, proof != null, script)
    }
}
