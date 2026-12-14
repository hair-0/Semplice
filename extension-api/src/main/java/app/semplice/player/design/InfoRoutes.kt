package app.semplice.player.design

import app.semplice.player.info.InfoEntry
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class InfoRoute(
    val kind: String, val key: String, val title: String, val artist: String = "", val trackId: String = "",
    val profile: InfoEntry? = null, val queryOnly: Boolean = false,
)

internal class InfoRoutes(initial: List<InfoRoute> = emptyList()) {
    private val pages = mutableStateListOf<InfoRoute>().apply { addAll(initial) }
    val current get() = pages.lastOrNull()
    fun open(route: InfoRoute) {
        if (current == route) return
        if (pages.size >= 8) pages.removeAt(0)
        pages.add(route.copy(profile = route.profile?.copy(aliases = emptyList())))
    }
    fun back() { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }
    fun clear() = pages.clear()
    fun snapshot() = Json.encodeToString(pages.toList())
}
internal val LocalInfoRoutes = staticCompositionLocalOf { InfoRoutes() }
@Composable internal fun rememberInfoRoutes() = rememberSaveable(saver = Saver<InfoRoutes,String>(
    save = { it.snapshot() }, restore = { InfoRoutes(Json.decodeFromString(it)) })) { InfoRoutes() }
