package app.semplice.player.plugins

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun approvedArtwork(raw: String): HttpUrl? = biliArtwork(raw) ?: raw.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.host == "i.ytimg.com"
}
