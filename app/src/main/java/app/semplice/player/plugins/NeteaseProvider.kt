package app.semplice.player.plugins

import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val NETEASE_ID = "netease"
internal const val NETEASE_PACKAGE = "com.netease.cloudmusic"
private val neteaseApi = "https://music.163.com/api/".toHttpUrl()
private const val pageSize = 20

internal fun neteaseTrackId(id: String) = id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id }?.let {
    PluginTrackId(NETEASE_ID, id, id)
}

internal fun neteasePage(id: String): HttpUrl {
    require(neteaseTrackId(id) != null)
    return "https://music.163.com/song".toHttpUrl().newBuilder().addQueryParameter("id", id).build()
}

internal fun PluginSearchResult.asNeteaseTrack(): PluginTrack {
    val id = neteaseTrackId(sourceId) ?: throw PluginFailure(PluginIssue.INVALID)
    return PluginTrack(id, title, artist, album, durationMs, 1, neteasePage(sourceId), artwork)
}

internal fun neteaseMedia(raw: String): HttpUrl? {
    val url = (if (raw.startsWith("//")) "https:$raw" else raw).toHttpUrlOrNull() ?: return null
    val host = url.host
    if (!(host == "music.126.net" || host.endsWith(".music.126.net") || host.endsWith(".music.163.com")) ||
        url.username.isNotEmpty() || url.password.isNotEmpty() || url.port !in setOf(80, 443)) return null
    return url.newBuilder().scheme("https").port(443).build()
}

internal fun neteaseMediaClient() = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .readTimeout(18, TimeUnit.SECONDS).addInterceptor { chain ->
        val url = chain.request().url
        if (!url.isHttps || neteaseMedia(url.toString()) != url) throw PluginFailure(PluginIssue.RESTRICTED)
        chain.proceed(chain.request())
    }.build()

internal class NeteaseProvider(
    client: OkHttpClient = OkHttpClient(),
    private val base: HttpUrl = neteaseApi,
    private val isEnabled: suspend () -> Boolean,
) : PluginSearchProvider {
    override val providerId = NETEASE_ID
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(14, TimeUnit.SECONDS).build()

    private val audioGate = Mutex()
    private val approved = LinkedHashMap<String, Pair<Long, PluginAudio>>()

    override suspend fun search(keyword: String, page: Int): PluginSearchPage {
        val clean = keyword.trim()
        if (clean.isEmpty() || clean.length > 200 || page !in 1..500) throw PluginFailure(PluginIssue.INVALID)
        val offset = (page - 1) * pageSize
        val result = get("cloudsearch/pc", mapOf("s" to clean, "type" to "1", "limit" to pageSize.toString(),
            "offset" to offset.toString())).obj("result") ?: throw PluginFailure(PluginIssue.PROTOCOL)
        val rows = result.array("songs")
        val songs = rows.mapNotNull { (it as? JsonObject)?.let(::neteaseResult) }.distinctBy { it.sourceId }
        if (rows.isNotEmpty() && songs.isEmpty()) throw PluginFailure(PluginIssue.PROTOCOL)
        val total = result.str("songCount").toIntOrNull()
        val more = if (total != null) offset + pageSize < total else rows.size >= pageSize
        return PluginSearchPage(songs, (page + 1).takeIf { more && songs.isNotEmpty() && page < 500 })
    }

    override suspend fun tracks(sourceId: String): List<PluginTrack> {
        if (neteaseTrackId(sourceId) == null) throw PluginFailure(PluginIssue.INVALID)
        val data = get("song/detail/", mapOf("id" to sourceId, "ids" to "[$sourceId]"))
        val full = data.array("songs").mapNotNull { (it as? JsonObject)?.let(::neteaseResult) }
            .firstOrNull { it.sourceId == sourceId } ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        return listOf(full.asNeteaseTrack())
    }

    override suspend fun resolveAudio(id: PluginTrackId): PluginAudio = audioGate.withLock {
        if (id != neteaseTrackId(id.sourceId)) throw PluginFailure(PluginIssue.INVALID)
        if (!isEnabled()) throw PluginFailure(PluginIssue.DISABLED)
        val now = System.nanoTime()
        approved[id.sourceId]?.let { (deadline, audio) -> if (deadline > now) return@withLock audio }
        val data = get("song/enhance/player/url", mapOf("ids" to "[${id.sourceId}]", "br" to "128000"))
        val row = data.array("data").filterIsInstance<JsonObject>().firstOrNull { it.str("id") == id.sourceId }
            ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val audio = neteaseAudio(row, id.sourceId)
        val ttl = (row.str("expi").toLongOrNull() ?: 40L).minus(5).coerceIn(1, 120)
        approved[id.sourceId] = (now + TimeUnit.SECONDS.toNanos(ttl)) to audio
        if (approved.size > 40) approved.keys.firstOrNull()?.let(approved::remove)
        audio
    }

    private suspend fun get(path: String, params: Map<String, String>): JsonObject {
        if (!isEnabled()) throw PluginFailure(PluginIssue.DISABLED)
        val url = base.resolve(path)?.newBuilder()?.apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }?.build() ?: throw PluginFailure(PluginIssue.INVALID)
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return http.consume(request) { response ->
            when (response.code) {
                429 -> throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = retryAfterMillis(response.header("Retry-After")))
                401, 403 -> throw PluginFailure(PluginIssue.RESTRICTED)
                200 -> Unit
                else -> throw PluginFailure(PluginIssue.NETWORK)
            }
            val source = response.body.source()
            if (source.request(2_097_153L)) throw PluginFailure(PluginIssue.PROTOCOL)
            val envelope = runCatching { Json.parseToJsonElement(source.readUtf8()) as JsonObject }
                .getOrElse { throw PluginFailure(PluginIssue.PROTOCOL) }
            when (envelope.str("code").toIntOrNull()) {
                200 -> envelope
                401, 403, -460 -> throw PluginFailure(PluginIssue.RESTRICTED)
                429 -> throw PluginFailure(PluginIssue.LIMIT)
                else -> throw PluginFailure(PluginIssue.UNAVAILABLE)
            }
        }
    }
}

internal fun neteaseResult(row: JsonObject): PluginSearchResult? {
    val id = row.str("id").takeIf { neteaseTrackId(it) != null } ?: return null
    val title = row.str("name").trim().take(250).takeIf(String::isNotEmpty) ?: return null
    val album = row.obj("al") ?: row.obj("album")
    val artists = row.array("ar").ifEmpty { row.array("artists") }.filterIsInstance<JsonObject>()
        .map { it.str("name").trim() }.filter(String::isNotEmpty).joinToString(" / ").take(250)
    val published = album?.str("publishTime")?.toLongOrNull()
        ?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).year.takeIf { year -> year in 1900..9999 } }
    val number = row.str("no").toIntOrNull()?.takeIf { it > 0 }
    val duration = row.str("dt").ifBlank { row.str("duration") }.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    return PluginSearchResult(id, title, artists, duration, album?.str("picUrl")?.let(::neteaseMedia),
        album?.str("name")?.trim()?.take(250).orEmpty(), published, number)
}

internal fun neteaseAudio(row: JsonObject, songId: String): PluginAudio {
    val available = row.str("code") == "200" &&
        row.obj("freeTrialPrivilege")?.str("cannotListenReason").orEmpty().let { it.isBlank() || it == "0" } &&
        row.str("type").lowercase() in setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")
    if (!available) throw PluginFailure(PluginIssue.RESTRICTED)
    val trial = row.obj("freeTrialInfo")
    val clip = trial?.let {
        val start = it.str("start").toDoubleOrNull()?.takeIf { s -> s.isFinite() && s >= 0.0 }
        val end = it.str("end").toDoubleOrNull()?.takeIf { s -> s.isFinite() && s <= 86_400.0 }
        if (start == null || end == null || end <= start) throw PluginFailure(PluginIssue.RESTRICTED)
        val startMs = (start * 1000).toLong()
        val endMs = (end * 1000).toLong()
        if (endMs <= startMs) throw PluginFailure(PluginIssue.RESTRICTED)
        PreviewClip(startMs, endMs)
    }
    if (clip == null && row.str("fee") != "0") throw PluginFailure(PluginIssue.RESTRICTED)
    val url = neteaseMedia(row.str("url")) ?: throw PluginFailure(PluginIssue.RESTRICTED)
    return PluginAudio(listOf(url), neteasePage(songId).toString(), clip)
}

private fun JsonObject.obj(name: String) = this[name] as? JsonObject
private fun JsonObject.array(name: String): List<JsonElement> = (this[name] as? JsonArray).orEmpty()
private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
