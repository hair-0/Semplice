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
)

data class PluginSearchPage(val results: List<PluginSearchResult>, val nextPage: Int?)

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

data class PluginAudio(val urls: List<HttpUrl>, val referer: String)

class PluginSearchRegistry(providers: List<PluginSearchProvider> = emptyList()) {
    private val byId = providers.associateBy { it.providerId }

    init {
        require(byId.size == providers.size && byId.keys.none(String::isBlank))
    }

    val providerIds: Set<String> get() = byId.keys.toSet()
    fun providerFor(id: String): PluginSearchProvider? = byId[id]
}
