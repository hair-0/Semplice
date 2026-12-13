package app.semplice.player.plugins

import okhttp3.HttpUrl

/** Search metadata is stable. A resolved URL is scoped to one connection, never an item ID. */
interface PluginSearchProvider {
    val providerId: String
    suspend fun search(keyword: String, page: Int): PluginSearchPage
    suspend fun tracks(sourceId: String): List<PluginTrack>
    suspend fun resolveAudio(id: PluginTrackId): PluginAudio
}

data class PluginTrackId(val providerId: String, val sourceId: String, val trackId: String)

data class PluginSearchResult(
    val sourceId: String,
    val title: String,
    val artist: String = "",
    val durationMs: Long = 0,
    val artwork: HttpUrl? = null,
    val album: String = "",
    val releaseYear: Int? = null,
    val trackNumber: Int? = null,
)

internal class YoutubeCursor(val owner: String, val page: Int, val token: String, val clientVersion: String)

data class PluginSearchPage(val results: List<PluginSearchResult>, val nextPage: Int?, val stale: Boolean = false) {
    // Ephemeral only. The first page owns its continuation even if another search evicts it.
    internal var youtubeCursor: YoutubeCursor? = null
}

data class PluginTrack(
    val id: PluginTrackId,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val part: Int,
    val sourceUrl: HttpUrl,
    val artwork: HttpUrl? = null,
)

data class PluginAudio(val urls: List<HttpUrl>, val referer: String, val localAudio: java.io.File? = null)

internal fun sourceTrackId(provider: String, source: String, track: String): PluginTrackId? = when (provider) {
    BILI_ID -> biliTrackId(source, track)
    YOUTUBE_ID -> youtubeTrackId(source, track)
    else -> null
}

internal fun onlineMediaId(mediaId: String): PluginTrackId? {
    if (!mediaId.startsWith("plugin:")) return null
    val fields = mediaId.removePrefix("plugin:").split(':')
    return if (fields.size == 3) sourceTrackId(fields[0], fields[1], fields[2]) else null
}

internal val PluginTrackId.sourceKey: String get() = "plugin:$providerId"
internal val PluginTrackId.mimeType: String? get() = if (providerId == BILI_ID) "audio/mp4" else null

class PluginSearchRegistry(providers: List<PluginSearchProvider> = emptyList()) {
    private val byId = providers.associateBy { it.providerId }

    init {
        require(byId.size == providers.size && byId.keys.none(String::isBlank))
    }

    val providerIds: Set<String> get() = byId.keys.toSet()
    fun providerFor(id: String): PluginSearchProvider? = byId[id]
}
