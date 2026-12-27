package app.semplice.player.script

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MAX_IMPORT_FILES = 12
private const val MAX_REVIEW_BYTES = 16 * 1024 * 1024

/** Only keep approved snapshots in memory until the sheet closes. Never persist grant URIs. */
internal data class ImportItem(
    val number: Int,
    val preview: PackagePreview? = null,
    val manifest: PluginManifest? = preview?.manifest,
    val issue: String? = null,
    val installed: Boolean = false,
)

internal suspend fun inspectPackages(
    count: Int,
    read: suspend (Int) -> PackagePreview,
): List<ImportItem> {
    require(count in 1..MAX_IMPORT_FILES) { "limit" }
    val seen = hashSetOf<String>()
    var remaining = MAX_REVIEW_BYTES
    return List(count) { index ->
        currentCoroutineContext().ensureActive()
        val number = index + 1
        try {
            val pkg = read(index)
            when {
                pkg.digest in seen -> ImportItem(number, manifest = pkg.manifest, issue = "duplicate")
                pkg.bytes.size > remaining -> ImportItem(number, manifest = pkg.manifest, issue = "memory")
                else -> {
                    seen.add(pkg.digest)
                    remaining -= pkg.bytes.size
                    ImportItem(number, pkg)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ImportItem(number, issue = importFailure(e))
        }
    }
}

/** Re-evaluate the remaining entries after each install, rollback or permission review. */
internal fun ImportItem.problem(old: InstalledPlugin?): String? {
    if (issue != null || preview == null || old == null) return issue
    if (preview.digest == old.digest) return "installed"
    if (old.signed && !preview.signed) return "signature"
    val order = comparePluginVersions(preview.manifest.version, old.manifest.version)
    return when {
        order < 0 -> "version"
        order == 0 -> "conflict"
        else -> null
    }
}

internal fun inheritedGrants(existing: InstalledPlugin?, pkg: PackagePreview): Set<String> {
    if (existing?.signed != true || !pkg.signed) return emptySet()
    val prior = existing.permissions.intersect(pkg.manifest.permissions.toSet())
    return if (existing.manifest.domains.containsAll(pkg.manifest.domains)) prior else prior - "network"
}
