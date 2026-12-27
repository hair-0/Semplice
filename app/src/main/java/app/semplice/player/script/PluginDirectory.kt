package app.semplice.player.script

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A user-supplied shortcut for the browser. Never passed to plugin code, previews or backups. */
internal fun releasePage(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    require(value.length <= 2048 && value.none { it.isISOControl() || it.isWhitespace() || it == '\\' }) { "https" }
    val url = requireNotNull(value.toHttpUrlOrNull()) { "https" }
    require(url.isHttps && url.port == 443 && url.query == null && url.fragment == null &&
        url.username.isEmpty() && url.password.isEmpty() && validDomainPattern(url.host) &&
        url.pathSegments.none { part -> part.any { it.isISOControl() } }) { "https" }
    if (url.host == "github.com") {
        // Strip a download name, branch or tag so subsequent releases are visible.
        importLink(value)
        val (owner, repo) = url.pathSegments
        return "https://github.com/$owner/${repo.removeSuffix(".git")}/releases"
    }
    return url.toString()
}

internal val InstalledPlugin.isBundled get() = signed && manifest.id in BUNDLED_PLUGIN_IDS

internal enum class PluginGroup { ALL, LIBRARY, REPORT, EXTERNAL }

internal fun InstalledPlugin.inGroup(group: PluginGroup) = when (group) {
    PluginGroup.ALL -> true
    PluginGroup.LIBRARY -> isBundled && manifest.id !in setOf("listening-statistics", "ai-statistics")
    PluginGroup.REPORT -> isBundled && manifest.id in setOf("listening-statistics", "ai-statistics")
    PluginGroup.EXTERNAL -> !isBundled
}

internal fun InstalledPlugin.matchesPlugin(query: String): Boolean {
    val term = query.trim()
    if (term.isEmpty()) return true
    return with(manifest) {
        listOfNotNull(name, nameEn, id, description, descriptionEn, author, version)
            .any { it.contains(term, ignoreCase = true) }
    }
}

internal fun PluginManifest.missingDependencies(
    installed: Map<String, InstalledPlugin>,
    ready: (InstalledPlugin) -> Boolean,
): Map<String, String> = dependencies.filter { (id, range) ->
    val other = installed[id]
    other == null || !ready(other) || !pluginVersionMatches(other.manifest.version, range)
}
