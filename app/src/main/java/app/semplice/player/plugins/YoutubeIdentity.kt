package app.semplice.player.plugins

import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val YOUTUBE_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
internal const val YOUTUBE_ID = "youtube"
private val videoId = Regex("[A-Za-z0-9_-]{11}")
internal fun youtubeTrackId(source: String, track: String) = if (source == track && videoId.matches(source))
    PluginTrackId(YOUTUBE_ID, source, track) else null
internal fun youtubePage(id: String) = "https://www.youtube.com/watch".toHttpUrl().newBuilder().addQueryParameter("v", id).build()
internal fun youtubeSearchPage(term: String) = "https://www.youtube.com/results".toHttpUrl().newBuilder().addQueryParameter("search_query", term).build()
internal fun youtubeMedia(url: HttpUrl) = url.isHttps && url.port == 443 && url.username.isEmpty() &&
    url.password.isEmpty() && url.host.endsWith(".googlevideo.com")

internal fun expiredYoutubeMedia(url: HttpUrl, nowMs: Long = System.currentTimeMillis()): Boolean =
    youtubeMedia(url) && url.queryParameter("expire")?.toLongOrNull()?.let { it > 0 && it <= nowMs / 1000 } == true
