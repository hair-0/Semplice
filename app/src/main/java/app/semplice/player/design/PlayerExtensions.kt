package app.semplice.player.design

import app.semplice.player.data.AppSettings
import app.semplice.player.data.DiscoverModule
import app.semplice.player.playback.QueueSong
import app.semplice.player.plugins.onlineMediaId

internal fun AppSettings.supports(id: DiscoverModule, capability: Capability, ai: Boolean = false): Boolean =
    extensionEnabled(id, ai) && installedExtensions[id]?.capabilities?.contains(capability) == true

internal class PlayerSource(val entry: ExtensionEntry, val provider: MediaSource, val url: String) {
    val download get() = Capability.DOWNLOAD in entry.capabilities
    val comments get() = provider.comments?.takeIf { Capability.COMMENTS in entry.capabilities }
}

/** Queues can survive disabling or uninstalling a provider. Do not revive it from a stored URL. */
internal fun AppSettings.playerSource(song: QueueSong, registry: Map<DiscoverModule, ExtensionEntry> = installedExtensions): PlayerSource? {
    val media = onlineMediaId(song.id) ?: return null
    val entry = registry.values.firstOrNull { it.mediaSource?.providerId == media.providerId } ?: return null
    if (!extensionEnabled(entry.id, ai = false) || Capability.STREAM !in entry.capabilities) return null
    val source = entry.mediaSource ?: return null
    val url = source.publicPage(media.sourceId, song.sourcePart?.takeIf { it > 0 })
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return PlayerSource(entry, source, url.toString())
}
