package app.semplice.player.plugins

/** A future plugin owns its search results. Its ID must be stable across app launches. */
interface PluginSearchProvider {
    val providerId: String
    suspend fun search(keyword: String): List<PluginSearchResult>
}

data class PluginTrackId(val providerId: String, val sourceId: String, val trackId: String)

data class PluginSearchResult(
    val id: PluginTrackId,
    val title: String,
    val artist: String = "",
    val album: String = "",
)

/** Empty in production until a plugin implementation and its installation flow exist. */
class PluginSearchRegistry(providers: List<PluginSearchProvider> = emptyList()) {
    private val byId = providers.associateBy { it.providerId }

    init {
        require(byId.size == providers.size && byId.keys.none(String::isBlank))
    }

    val providerIds: Set<String> get() = byId.keys.toSet()
    fun providerFor(id: String): PluginSearchProvider? = byId[id]
}
