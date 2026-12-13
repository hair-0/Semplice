package app.semplice.player.plugins

import app.semplice.player.BuildConfig
import app.semplice.player.playback.parseLyrics
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.portableLyrics
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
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

internal enum class LyricSource(val label: String) { LRCLIB("LRCLIB"), KUGOU("KuGou"), QQ("QQ Music"), AMLL("AMLL") }

internal data class LyricMatch(val id: String, val title: String, val artist: String, val source: LyricSource,
    val key: String = "", val plain: String = "", val timed: String = "", val durationMs: Long = 0,
    val rows: List<LyricLine>? = null)
internal data class LyricVersions(val plain: String, val timed: String, val rows: List<LyricLine>? = null)
internal data class MatchedLyricVersions(val versions: LyricVersions, val verified: Boolean)
internal class LyricsRateLimit : IOException()

internal class DirectLyrics(client: OkHttpClient = OkHttpClient()) {
    private suspend fun amll(name: String, artist: String, duration: Long): List<LyricMatch> {
        val term = listOf(artist, name).filter(String::isNotBlank).joinToString(" ")
        val endpoint = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term).addQueryParameter("entity", "song").addQueryParameter("limit", "12")
            .addQueryParameter("country", if (term.any { it.code in 0x3040..0x30ff }) "JP" else if (term.any { it.code in 0x3400..0x9fff }) "HK" else "US").build()
        val rows = ((json(endpoint) as? JsonObject)?.get("results") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .sortedBy { kotlin.math.abs((it.field("trackTimeMillis").toLongOrNull() ?: 0L) - duration) }
        val result = mutableListOf<LyricMatch>()
        for (row in rows.distinctBy { it.field("trackId") }.take(5)) {
            val id = row.field("trackId").toLongOrNull()?.takeIf { it > 0 } ?: continue
            val url = "https://raw.githubusercontent.com/amll-dev/amll-ttml-db/refs/heads/main/am-lyrics/$id.ttml"
            val raw = http.consume(Request.Builder().url(url).build()) {
                if (it.code == 404) null else {
                    if (!it.isSuccessful || it.body.source().request(524289L)) throw IOException("AMLL unavailable")
                    ttmlLines(it.body.string())
                }
            } ?: continue
            if (raw.any { it.timeMs != null }) result.add(LyricMatch(id.toString(), row.field("trackName"),
                row.field("artistName"), LyricSource.AMLL, timed = portableLyrics(raw).decodeToString(),
                durationMs = row.field("trackTimeMillis").toLongOrNull() ?: 0, rows = raw))
        }
        return result
    }

    private suspend fun qq(name: String, artist: String): List<LyricMatch> {
        val params = kotlinx.serialization.json.buildJsonObject {
            put("comm", JsonObject(mapOf("ct" to JsonPrimitive(24), "cv" to JsonPrimitive(0))))
            put("req_1", kotlinx.serialization.json.buildJsonObject {
                put("method", JsonPrimitive("DoSearchForQQMusicDesktop"))
                put("module", JsonPrimitive("music.search.SearchCgiService"))
                put("param", JsonObject(mapOf("query" to JsonPrimitive("$artist $name".trim()), "page_num" to JsonPrimitive(1),
                    "num_per_page" to JsonPrimitive(15), "search_type" to JsonPrimitive(0))))
            })
        }
        val url = "https://u.y.qq.com/cgi-bin/musicu.fcg".toHttpUrl().newBuilder()
            .addQueryParameter("format", "json").addQueryParameter("data", params.toString()).build()
        val reply = ((json(url) as? JsonObject)?.get("req_1") as? JsonObject) ?: throw IOException("QQ Music unavailable")
        if (reply.field("code") != "0") throw IOException("QQ Music unavailable")
        val data = reply["data"] as? JsonObject
        val song = ((data?.get("body") as? JsonObject)?.get("song") as? JsonObject)
        return (song?.get("list") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
            val mid = it.field("mid").takeIf { value -> value.matches(Regex("[A-Za-z0-9]{1,30}")) } ?: return@mapNotNull null
            val singer = (it["singer"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().joinToString(" / ") { s -> s.field("name") }
            LyricMatch(mid, it.field("title").ifBlank { it.field("name") }, singer, LyricSource.QQ, durationMs = (it.field("interval").toLongOrNull() ?: 0) * 1000)
        }
    }

    private val http = client.newBuilder().followRedirects(false).callTimeout(18, TimeUnit.SECONDS).build()
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    suspend fun search(source: LyricSource, title: String, artist: String, duration: Long): List<LyricMatch> = withContext(Dispatchers.IO) {
        val name = title.trim().take(250)
        val singer = artist.trim().take(250)
        if (name.isEmpty()) return@withContext emptyList()
        val url = when (source) {
            LyricSource.AMLL -> return@withContext amll(name, singer, duration)
            LyricSource.QQ -> return@withContext qq(name, singer)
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
                LyricSource.QQ, LyricSource.AMLL -> return@mapNotNull null
                LyricSource.LRCLIB -> LyricMatch(id, row.field("trackName"), row.field("artistName"), source,
                    plain = row.field("plainLyrics"), timed = row.field("syncedLyrics"), durationMs = (row.field("duration").toDoubleOrNull()?.times(1000))?.toLong() ?: 0)
                LyricSource.KUGOU -> LyricMatch(id, row.field("song"), row.field("singer"), source, key = row.field("accesskey"), durationMs = row.field("duration").toLongOrNull() ?: 0)
            }
            item.takeIf { it.title.isNotBlank() && (it.plain.isNotBlank() || it.timed.isNotBlank() || it.key.isNotBlank()) }
        }.distinctBy { it.id }
    }

    suspend fun bestMatch(title: String, artist: String, duration: Long, allowed: List<LyricSource>): MatchedLyricVersions? =
        kotlinx.coroutines.supervisorScope {
            val pending = allowed.map { source -> async {
                try {
                    val matches = search(source, title, artist, duration).filter { it.title.trim().equals(title.trim(), true) }
                    val exact = matches.firstOrNull { artist.isNotBlank() && it.artist.trim().equals(artist.trim(), true) }
                    val candidate = exact ?: matches.firstOrNull()
                    Result.success(candidate?.let { MatchedLyricVersions(read(it), exact != null) })
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (error: Exception) { Result.failure(error) }
            } }
            var best: MatchedLyricVersions? = null
            var bestRank = 0
            var limited = false
            try {
                for (request in pending) {
                    val result = request.await()
                    if (result.exceptionOrNull() is LyricsRateLimit) limited = true
                    val match = result.getOrNull() ?: continue
                    val timed = match.versions.timed.isNotBlank()
                    if (!timed && match.versions.plain.isBlank()) continue
                    if (match.verified && timed) return@supervisorScope match
                    val rank = if (match.verified) 3 else if (timed) 2 else 1
                    if (rank > bestRank) { best = match; bestRank = rank }
                }
                if (best == null && limited) throw LyricsRateLimit()
                best
            } finally { pending.forEach { it.cancel() } }
        }

    suspend fun read(match: LyricMatch): LyricVersions = withContext(Dispatchers.IO) {
        var structured = match.rows
        val raw = if (match.source == LyricSource.KUGOU) {
            val url = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder().addQueryParameter("client", "pc")
                .addQueryParameter("ver", "1").addQueryParameter("id", match.id).addQueryParameter("accesskey", match.key)
                .addQueryParameter("fmt", "lrc").addQueryParameter("charset", "utf8").build()
            val data = (json(url) as? JsonObject)?.field("content").orEmpty().filterNot(Char::isWhitespace)
            if (data.isBlank() || data.length > 700_000) throw IOException("Invalid lyrics")
            Base64.getDecoder().decode(data).decodeToString(throwOnInvalidSequence = true)
        } else if (match.source == LyricSource.QQ) {
            val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg".toHttpUrl().newBuilder()
                .addQueryParameter("songmid", match.id).addQueryParameter("format", "json").addQueryParameter("nobase64", "1").build()
            val payload = json(url) as? JsonObject
            fun lyrics(key: String) = payload?.field(key).orEmpty().replace("&#10;", "\n")
                .replace("&#13;", "").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")
            val original = lyrics("lyric")
            val translation = lyrics("trans")
            if (translation.isBlank()) original else {
                val pairs = attachTranslatedRows(parseLyrics(original), parseLyrics(translation))
                structured = pairs
                portableLyrics(pairs).decodeToString()
            }
        } else match.timed
        val timed = raw.takeIf { it.toByteArray().size <= 512 * 1024 && parseLyrics(it).any { line -> line.timeMs != null } }.orEmpty()
        val plain = match.plain.ifBlank { parseLyrics(raw).joinToString("\n") { it.text } }
        if (plain.isBlank() || plain.toByteArray().size > 512 * 1024 || parseLyrics(plain).isEmpty()) throw IOException("Empty lyrics")
        LyricVersions(plain, timed, structured)
    }

    private suspend fun json(url: HttpUrl): kotlinx.serialization.json.JsonElement {
        if ((blockedUntil[url.host] ?: 0L) > System.currentTimeMillis()) throw LyricsRateLimit()
        val request = Request.Builder().url(url).apply { if (url.host.endsWith(".qq.com")) header("Referer", "https://y.qq.com/") }.header("Accept", "application/json")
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
