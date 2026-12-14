package app.semplice.player.downloads

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class CommonsRecording(val pageId: Long, val title: String, val artist: String, val license: String,
    val licenseUrl: String, val file: HttpUrl, val seconds: Double) {
    val page get() = "https://commons.wikimedia.org/w/index.php?curid=$pageId"
    val attribution get() = "$title — $artist. $license ($licenseUrl). $page. Audio extracted from the original recording."

    companion object {
        fun selectedPage(raw: String): Long? {
            val url = raw.toHttpUrlOrNull() ?: return null
            return url.queryParameter("curid")?.toLongOrNull()?.takeIf { it > 0 && raw == "https://commons.wikimedia.org/w/index.php?curid=$it" }
        }
    }
}
