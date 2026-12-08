package app.semplice.player.plugins

import app.semplice.player.BuildConfig
import app.semplice.player.playback.parseLyrics
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal enum class LyricSource(val label: String) { LRCLIB("LRCLIB"), KUGOU("KuGou") }

internal data class LyricMatch(val id: String, val title: String, val artist: String, val source: LyricSource,
    val key: String = "", val plain: String = "", val timed: String = "")
internal data class LyricVersions(val plain: String, val timed: String)
internal class LyricsRateLimit : IOException()

internal class DirectLyrics(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).callTimeout(18, TimeUnit.SECONDS).build()
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    suspend fun search(source: LyricSource, title: String, artist: String, duration: Long): List<LyricMatch> = withContext(Dispatchers.IO) {
        val name = title.trim().take(250)
        val singer = artist.trim().take(250)
        if (name.isEmpty()) return@withContext emptyList()
        val url = when (source) {
            LyricSource.LRCLIB -> "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", name).apply { if (singer.isNotBlank()) addQueryParameter("artist_name", singer) }
            LyricSource.KUGOU -> "https://lyrics.kugou.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("ver", "1").addQueryParameter("client", "pc").addQueryParameter("man", "yes")
                .addQueryParameter("keyword", listOf(singer, name).filter(String::isNotBlank).joinToString(" - "))
                .apply { if (duration > 0) addQueryParameter("duration", duration.toString()) }
        }
        val json = json(url.build())
        val rows = (if (source == LyricSource.LRCLIB) json else (json as? JsonObject)?.get("candidates")) as? JsonArray
        rows.orEmpty().filterIsInstance<JsonObject>().take(24).mapNotNull { row ->
            val id = row.field("id").takeIf { it.toLongOrNull()?.let { v -> v > 0 } == true } ?: return@mapNotNull null
            val item = when (source) {
                LyricSource.LRCLIB -> LyricMatch(id, row.field("trackName"), row.field("artistName"), source,
                    plain = row.field("plainLyrics"), timed = row.field("syncedLyrics"))
                LyricSource.KUGOU -> LyricMatch(id, row.field("song"), row.field("singer"), source, key = row.field("accesskey"))
            }
            item.takeIf { it.title.isNotBlank() && (it.plain.isNotBlank() || it.timed.isNotBlank() || it.key.isNotBlank()) }
        }.distinctBy { it.id }
    }

    suspend fun read(match: LyricMatch): LyricVersions = withContext(Dispatchers.IO) {
        val raw = if (match.source == LyricSource.KUGOU) {
            val url = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder().addQueryParameter("client", "pc")
                .addQueryParameter("ver", "1").addQueryParameter("id", match.id).addQueryParameter("accesskey", match.key)
                .addQueryParameter("fmt", "lrc").addQueryParameter("charset", "utf8").build()
            val data = (json(url) as? JsonObject)?.field("content").orEmpty().filterNot(Char::isWhitespace)
            if (data.isBlank() || data.length > 700_000) throw IOException("Invalid lyrics")
            Base64.getDecoder().decode(data).decodeToString(throwOnInvalidSequence = true)
        } else match.timed
        val timed = raw.takeIf { it.toByteArray().size <= 512 * 1024 && parseLyrics(it).any { line -> line.timeMs != null } }.orEmpty()
        val plain = match.plain.ifBlank { parseLyrics(raw).joinToString("\n") { it.text } }
        if (plain.isBlank() || plain.toByteArray().size > 512 * 1024 || parseLyrics(plain).isEmpty()) throw IOException("Empty lyrics")
        LyricVersions(plain, timed)
    }

    private suspend fun json(url: HttpUrl): kotlinx.serialization.json.JsonElement {
        if ((blockedUntil[url.host] ?: 0L) > System.currentTimeMillis()) throw LyricsRateLimit()
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Semplice/${BuildConfig.VERSION_NAME} (https://github.com/hair-0/Semplice)").build()
        return http.consume(request) { response ->
            if (response.code == 429 || response.code == 503 && response.header("Retry-After") != null) {
                val now = System.currentTimeMillis()
                val header = response.header("Retry-After").orEmpty()
                val numeric = header.toLongOrNull()?.coerceIn(1, 86400)?.let { now + it * 1000 }
                val date = if (numeric == null) runCatching {
                    java.time.ZonedDateTime.parse(header, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli()
                }.getOrNull() else null
                blockedUntil[url.host] = numeric ?: date ?: (now + 60_000)
                throw LyricsRateLimit()
            }
            if (!response.isSuccessful || response.body.source().request(3_145_729L)) throw IOException("Lyrics source unavailable")
            Json.parseToJsonElement(response.body.string())
        }
    }
}

private fun JsonObject.field(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
