package app.semplice.player.info

import java.io.IOException

internal class PublicMusicInfo(allowed: suspend () -> Boolean) : MusicInfoProvider {
    override suspend fun search(kind: String, name: String, artist: String): InfoPage = throw IOException("Disabled")
    override suspend fun details(item: InfoEntry): InfoPage = throw IOException("Disabled")
}
