package app.semplice.player.plugins

import android.content.Context
import android.graphics.Bitmap
import app.semplice.player.script.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal fun JsonObject.mediaTrack(p: PluginManifest): PluginTrack {
    val id = requireNotNull(sourceTrackId(p.id, str("sourceId"), str("trackId")))
    require(str("title").isNotBlank())
    return PluginTrack(id, str("title").take(512), str("artist").take(512), str("album").take(512),
        num("durationMs").coerceIn(0L,604800000L), num("part").toInt().coerceAtLeast(1),
        pluginNetworkUrl(str("sourceUrl"),p.domains),
        str("artwork").takeIf { it.isNotBlank() }?.let { runCatching { pluginNetworkUrl(it,p.domains) }.getOrNull() })
}

internal class ScriptSource(override val providerId: String, private val host: ScriptHost) : PluginSearchProvider {
    override suspend fun search(keyword: String, page: Int): PluginSearchPage {
        val result = host.invoke(providerId,"search",buildJsonObject { put("query",keyword); put("page",page) })
        return PluginSearchPage(result.jsonObject.array("rows").mapNotNull {
            val row = it.jsonObject
            val data = row["data"] as? JsonObject ?: return@mapNotNull null
            val id = data.str("sourceId").ifBlank { return@mapNotNull null }
            PluginSearchResult(id,row.str("title"),row.str("subtitle"))
        }, null)
    }
    override suspend fun tracks(sourceId: String): List<PluginTrack> {
        val p = host.store.installed.value.firstOrNull { it.manifest.id == providerId && it.enabled }
            ?: throw PluginFailure(PluginIssue.DISABLED)
        return host.invoke(providerId,"tracks",buildJsonObject { put("sourceId",sourceId) },digest = p.digest)
            .jsonArray.map { it.jsonObject.mediaTrack(p.manifest) }
    }
    override suspend fun resolveAudio(id: PluginTrackId): PluginAudio = host.resolve(id)
}

internal class BiliArtwork(private val host: ScriptHost) {
    suspend fun load(raw: String): Bitmap? = forEmbedding(raw)?.let { decodeIcon(it, 512) }
    suspend fun forEmbedding(raw: String): ByteArray? {
        val p = host.store.installed.value.firstOrNull {
            it.enabled && "stream" in it.manifest.capabilities &&
                runCatching { pluginNetworkUrl(raw,it.manifest.domains) }.isSuccess
        } ?: return null
        return try { host.image(p,raw).takeIf { decodeIcon(it) != null } }
        catch(e: kotlinx.coroutines.CancellationException) { throw e }
        catch(_:Exception) { null }
    }
}

internal class PublicSabr(context: Context) {
    private val caches = listOf("youtube-audio","script-audio").map { File(context.cacheDir,it) }
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        caches.forEach { it.listFiles().orEmpty().filter(File::isFile).forEach(File::delete) }
    }
}
