package app.semplice.player.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import app.semplice.player.ExtensionHost
import app.semplice.player.data.AppSettings
import app.semplice.player.data.DiscoverModule
import app.semplice.player.playback.NowPlaying
import okhttp3.HttpUrl

internal const val HOST_API = 1
internal enum class Capability { SEARCH, STREAM, DOWNLOAD, COMMENTS, LYRICS, TRANSLATION, MODEL, METADATA,
    COVER, BATCH, LISTENING, DIRECTORY, USAGE }

/** Only the owning extension constructs public URLs or decides how to open its comments. */
internal class MediaSource(
    val providerId: String,
    val publicPage: (sourceId: String, part: Int?) -> HttpUrl,
    val openOnErrorLabel: Int? = null,
    val comments: (@Composable (ExtensionHost, String, () -> Unit) -> Unit)? = null,
)

internal class ExtensionEntry(
    val id: DiscoverModule,
    val version: String,
    val capabilities: Set<Capability>,
    val api: Int = HOST_API,
    val mediaSource: MediaSource? = null,
    val page: @Composable (ExtensionHost, ExtensionNavigation) -> Unit,
)
internal class ExtensionNavigation(
    val now: NowPlaying, val bottom: Dp, val back: () -> Unit, val settings: () -> Unit, val downloads: () -> Unit,
)

internal fun registerExtensions(entries: List<ExtensionEntry>): Map<DiscoverModule, ExtensionEntry> {
    require(entries.all { it.api == HOST_API && it.version.isNotBlank() && it.capabilities.isNotEmpty() })
    val providers = entries.mapNotNull { it.mediaSource?.providerId }
    require(providers.none(String::isBlank) && providers.distinct().size == providers.size)
    return entries.associateBy { it.id }.also { require(it.size == entries.size) }
}

internal fun AppSettings.extensionEnabled(id: DiscoverModule, ai: Boolean) = when (id) {
    DiscoverModule.YOUTUBE -> youtubeEnabled
    DiscoverModule.BILIBILI -> bilibiliEnabled
    DiscoverModule.LYRICS -> lyricsEnabled
    DiscoverModule.AI -> ai
    DiscoverModule.INFO -> infoEnabled
    else -> id !in disabledModules
}
