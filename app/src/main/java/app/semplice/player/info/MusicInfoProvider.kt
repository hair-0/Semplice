package app.semplice.player.info

import app.semplice.player.ai.text
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class InfoEntry(
    val uid: String, val name: String, val context: String = "", val artist: String = "",
    val date: String = "", val type: String = "", val edition: String = "", val collaboration: Boolean = false,
    val reissue: Boolean = false, val store: String = "", val aliases: List<String> = emptyList(),
) {
    val kind get() = if (uid.startsWith("artist:")) ARTIST else ALBUM
    val mb get() = uid.contains(":mb:") || uid.startsWith("album:release:")
    val id get() = uid.substringAfterLast(':')
}

@Serializable internal data class InfoPage(
    val item: InfoEntry? = null, val about: String = "", val official: String = "",
    val rows: List<InfoEntry> = emptyList(), val tracks: List<String> = emptyList(),
    val partial: Boolean = false, val wiki: String = "",
)

internal interface MusicInfoProvider {
    suspend fun search(kind: String, name: String, artist: String): InfoPage
    suspend fun details(item: InfoEntry): InfoPage
    suspend fun portrait(uid: String): PortraitBytes? = null
    suspend fun portraits(uid: String): List<PortraitBytes> = listOfNotNull(portrait(uid))
}

internal object BrainzGate {
    private val lock = Mutex()
    private var last = 0L
    suspend fun <T> request(call: suspend () -> T): T = lock.withLock {
        val now = System.nanoTime() / 1_000_000
        if (last != 0L) delay((1050 - (now - last)).coerceAtLeast(0))
        last = System.nanoTime() / 1_000_000
        call()
    }
}

internal val brainzId = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)
internal val musicId = Regex("(?:(?:artist|album):(?:mb|local)|album:release):[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|(artist|album):apple:[A-Z]{2}:[1-9][0-9]{0,18}")

internal fun InfoEntry.sourceUrl(): String = when {
    !musicId.matches(uid) || uid.contains(":local:") -> ""
    uid.startsWith("album:release:") -> "https://musicbrainz.org/release/$id"
    mb -> "https://musicbrainz.org/" + (if (kind == ARTIST) "artist/" else "release-group/") + id
    else -> "https://music.apple.com/" + uid.split(':')[2].lowercase(Locale.ROOT) +
        (if (kind == ARTIST) "/artist/" else "/album/") + id
}
