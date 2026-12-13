package app.semplice.player.plugins

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val BILI_ID = "bilibili"
internal const val BILI_DOWNLOAD_SOURCE = "plugin:bilibili"
private val videoId = Regex("BV[0-9A-Za-z]{10}")
private val apiBase = "https://api.bilibili.com/".toHttpUrl()
private const val userAgent = "Mozilla/5.0"

internal enum class PluginIssue { INVALID, RESTRICTED, VERIFY, LIMIT, UNAVAILABLE, NETWORK, PROTOCOL, DISABLED }
internal class PluginFailure(val issue: PluginIssue, cause: Throwable? = null, val retryAfterMs: Long? = null) :
    IOException(issue.name, cause)

internal sealed interface BiliQuery {
    data class Keyword(val text: String) : BiliQuery
    data class Video(val id: String, val part: Int?) : BiliQuery
}

internal fun parseBiliQuery(input: String): BiliQuery {
    val text = input.trim()
    if (text.isEmpty() || text.length > 2_048) throw PluginFailure(PluginIssue.INVALID)
    if (videoId.matches(text)) return BiliQuery.Video(text, null)
    if (!text.contains("://") && !text.startsWith("www.bilibili.com/") && !text.startsWith("b23.tv/")) {
        if (text.length > 200) throw PluginFailure(PluginIssue.INVALID)
        return BiliQuery.Keyword(text)
    }
    val url = (if (text.startsWith("www.")) "https://$text" else text).toHttpUrlOrNull()
        ?.takeIf { it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            it.host in setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com") }
        ?: throw PluginFailure(PluginIssue.INVALID)
    val path = url.pathSegments.filter(String::isNotEmpty)
    if (path.size != 2 || path[0] != "video" || !videoId.matches(path[1])) throw PluginFailure(PluginIssue.INVALID)
    val rawPart = url.queryParameter("p")
    val part = rawPart?.toIntOrNull()?.takeIf { it > 0 }
    if (rawPart != null && part == null) throw PluginFailure(PluginIssue.INVALID)
    return BiliQuery.Video(path[1], part)
}

internal fun bilibiliPage(id: String, part: Int? = null): HttpUrl {
    if (!videoId.matches(id)) throw PluginFailure(PluginIssue.INVALID)
    return "https://www.bilibili.com/video/".toHttpUrl().newBuilder()
        .addPathSegment(id).apply { if (part != null) addQueryParameter("p", part.toString()) }.build()
}

internal fun bilibiliSearchPage(keyword: String): HttpUrl =
    "https://search.bilibili.com/video".toHttpUrl().newBuilder()
        .addQueryParameter("keyword", keyword).build()

internal fun biliOfficialNavigation(url: HttpUrl): Boolean = url.isHttps && url.port == 443 &&
    url.username.isEmpty() && url.password.isEmpty() &&
    (url.host == "bilibili.com" || url.host.endsWith(".bilibili.com") || url.host == "b23.tv")

/** Shares commonly contain a bracketed title, tracking parameters and an official short link. */
internal fun biliSharedLink(input: String): HttpUrl? {
    val text = input.trim().takeIf { it.length in 1..4096 } ?: return null
    if (videoId.matches(text)) return bilibiliPage(text)
    val candidates = Regex("""https://[^\s<>「」【】]+""", RegexOption.IGNORE_CASE).findAll(text)
    for (match in candidates.take(8)) {
        val url = match.value.trimEnd('.', ',', '。', '，', ')', '）').toHttpUrlOrNull() ?: continue
        if (!biliOfficialNavigation(url)) continue
        val parts = url.pathSegments.filter(String::isNotEmpty)
        if (url.host == "b23.tv" && parts.size == 1 && parts.single().matches(Regex("[A-Za-z0-9_-]{4,32}"))) {
            return url.newBuilder().query(null).fragment(null).build()
        }
        val video = runCatching { parseBiliQuery(url.toString()) }.getOrNull() as? BiliQuery.Video ?: continue
        return bilibiliPage(video.id, video.part)
    }
    return null
}

internal fun biliArtwork(raw: String): HttpUrl? =
    (if (raw.startsWith("//")) "https:$raw" else raw).toHttpUrlOrNull()?.takeIf {
        it.port == (if (it.isHttps) 443 else 80) && it.username.isEmpty() && it.password.isEmpty() &&
            (it.host == "hdslb.com" || it.host.endsWith(".hdslb.com"))
    }?.let { if (it.isHttps) it else it.newBuilder().scheme("https").port(443).build() }

internal fun biliTrackId(source: String, track: String): PluginTrackId? =
    if (videoId.matches(source) && track.toLongOrNull()?.let { it > 0 && it.toString() == track } == true) {
        PluginTrackId(BILI_ID, source, track)
    } else null

internal fun PluginTrackId.downloadKey() = "$sourceId:$trackId"
internal fun parseBiliTrackKey(key: String) = biliTrackId(key.substringBefore(':'), key.substringAfter(':', ""))

internal fun allowedBiliMedia(url: HttpUrl): Boolean =
    url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        listOf("bilivideo.com", "bilivideo.cn").any { url.host == it || url.host.endsWith(".$it") }

internal fun biliMediaClient(
    client: OkHttpClient = OkHttpClient(),
    allowed: (HttpUrl) -> Boolean = ::allowedBiliMedia,
): OkHttpClient = client.newBuilder()
    .followRedirects(false).followSslRedirects(false)
    .connectTimeout(12, TimeUnit.SECONDS).readTimeout(18, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        var request = chain.request()
        repeat(5) {
            if (!allowed(request.url)) throw PluginFailure(PluginIssue.UNAVAILABLE)
            val response = chain.proceed(request)
            if (response.code !in setOf(301, 302, 303, 307, 308)) return@addInterceptor response
            val next = response.use { it.header("Location")?.let(request.url::resolve) }
                ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
            request = request.newBuilder().url(next).build()
        }
        throw PluginFailure(PluginIssue.UNAVAILABLE)
    }.build()

internal class BilibiliProvider(
    client: OkHttpClient = OkHttpClient(),
    private val endpoint: HttpUrl = apiBase,
    private val mediaAllowed: (HttpUrl) -> Boolean = ::allowedBiliMedia,
    private val isEnabled: suspend () -> Boolean = { true },
) : PluginSearchProvider {
    override val providerId = BILI_ID
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(18, TimeUnit.SECONDS).build()

    override suspend fun search(keyword: String, page: Int): PluginSearchPage {
        require(page > 0)
        val data = get("x/web-interface/search/type", mapOf(
            "search_type" to "video", "page_size" to "20", "keyword" to keyword, "page" to page.toString(),
        ))
        return readBiliSearch(data, page)
    }

    override suspend fun tracks(sourceId: String): List<PluginTrack> {
        if (!videoId.matches(sourceId)) throw PluginFailure(PluginIssue.INVALID)
        val data = get("x/web-interface/view", mapOf("bvid" to sourceId))
        val title = plainTitle(data.text("title")).ifBlank { sourceId }
        val artist = plainTitle(data.obj("owner").text("name"))
        val artwork = biliArtwork(data.text("pic"))
        val pages = data.array("pages")
        return pages.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val id = biliTrackId(sourceId, item.text("cid")) ?: return@mapNotNull null
            val part = item.text("page").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            PluginTrack(id, if (pages.size == 1) title else plainTitle(item.text("part")).ifBlank { title },
                artist, if (pages.size == 1) "" else title, durationMs(item.text("duration")),
                part, bilibiliPage(sourceId, part.takeIf { pages.size > 1 }), artwork)
        }.distinctBy { it.id }.sortedBy { it.part }.ifEmpty { throw PluginFailure(PluginIssue.UNAVAILABLE) }
    }

    override suspend fun resolveAudio(id: PluginTrackId): PluginAudio {
        if (id.providerId != providerId || biliTrackId(id.sourceId, id.trackId) == null) throw PluginFailure(PluginIssue.INVALID)
        val data = get("x/player/playurl", mapOf("bvid" to id.sourceId, "cid" to id.trackId, "fnval" to "16"))
        return readBiliAudio(data, id.sourceId, mediaAllowed)
    }

    private suspend fun get(path: String, params: Map<String, String>): JsonObject {
        if (!isEnabled()) throw PluginFailure(PluginIssue.DISABLED)
        val url = endpoint.resolve(path)?.newBuilder()?.apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            ?.build() ?: throw PluginFailure(PluginIssue.INVALID)
        val request = Request.Builder().url(url).header("User-Agent", userAgent)
            .header("Referer", "https://www.bilibili.com/").header("Accept", "application/json").build()
        return http.consume(request) { response ->
            when (response.code) {
                429 -> throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = retryAfterMillis(response.header("Retry-After")))
                412 -> throw PluginFailure(PluginIssue.VERIFY, retryAfterMs = retryAfterMillis(response.header("Retry-After")))
                401, 403, 404, 451 -> throw PluginFailure(PluginIssue.RESTRICTED)
                200 -> Unit
                else -> throw PluginFailure(PluginIssue.NETWORK)
            }
            val bytes = response.body.source()
            if (bytes.request(2_097_153L)) throw PluginFailure(PluginIssue.PROTOCOL)
            try {
                readBiliEnvelope(bytes.readUtf8())
            } catch (e: PluginFailure) {
                throw PluginFailure(e.issue, e, retryAfterMillis(response.header("Retry-After")))
            }
        }
    }
}

internal fun readBiliEnvelope(body: String): JsonObject {
    val result = runCatching { Json.parseToJsonElement(body) as JsonObject }
        .getOrElse { throw PluginFailure(PluginIssue.PROTOCOL, it) }
    val data = result["data"] as? JsonObject
    if (result.text("v_voucher").isNotBlank() || data?.text("v_voucher").orEmpty().isNotBlank()) {
        throw PluginFailure(PluginIssue.VERIFY)
    }
    return when (result.text("code").toIntOrNull()) {
        0 -> data ?: throw PluginFailure(PluginIssue.PROTOCOL)
        -412, -352 -> throw PluginFailure(PluginIssue.VERIFY)
        -509, 429 -> throw PluginFailure(PluginIssue.LIMIT)
        -101, -403, -404, 62002, 62004, 62012 -> throw PluginFailure(PluginIssue.RESTRICTED)
        null -> throw PluginFailure(PluginIssue.PROTOCOL)
        else -> throw PluginFailure(PluginIssue.UNAVAILABLE)
    }
}

internal fun readBiliSearch(data: JsonObject, page: Int): PluginSearchPage {
    val total = data.text("numResults").toLongOrNull()
    val rows = data["result"] as? JsonArray ?: if (total == 0L && data["result"].let { it == null || it == JsonNull }) {
        return PluginSearchPage(emptyList(), null)
    } else throw PluginFailure(PluginIssue.PROTOCOL)
    val results = rows.mapNotNull { row ->
        val item = row as? JsonObject ?: return@mapNotNull null
        if (item.text("type").let { it.isNotEmpty() && it != "video" }) return@mapNotNull null
        val id = item.text("bvid").takeIf(videoId::matches) ?: return@mapNotNull null
        val title = plainTitle(item.text("title"))
        if (title.isBlank()) return@mapNotNull null
        PluginSearchResult(id, title, plainTitle(item.text("author")), durationMs(item.text("duration")), biliArtwork(item.text("pic")))
    }.distinctBy { it.sourceId }
    if (rows.isNotEmpty() && results.isEmpty()) throw PluginFailure(PluginIssue.PROTOCOL)
    val pageSize = data.text("pagesize").toLongOrNull()?.takeIf { it > 0 } ?: 20L
    val hasMore = data.text("numPages").toIntOrNull()?.let { page < it } ?: (total != null && page * pageSize < total)
    val next = if (hasMore && results.isNotEmpty()) page + 1 else null
    return PluginSearchPage(results, next)
}

internal fun readBiliAudio(data: JsonObject, bvid: String, allowed: (HttpUrl) -> Boolean = ::allowedBiliMedia): PluginAudio {
    if (data.text("is_preview") in setOf("1", "true") || data.text("is_drm") in setOf("1", "true")) {
        throw PluginFailure(PluginIssue.RESTRICTED)
    }
    val urls = data.obj("dash").array("audio").filterIsInstance<JsonObject>()
        .filter { it.text("codecs").startsWith("mp4a.") && it.text("is_drm") !in setOf("1", "true") }
        .sortedByDescending { it.text("bandwidth").toLongOrNull() ?: 0 }
        .firstNotNullOfOrNull { row ->
            val values = listOf(row.text("baseUrl").ifEmpty { row.text("base_url") }) +
                (row.array("backupUrl") + row.array("backup_url")).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            values.mapNotNull { it.toHttpUrlOrNull()?.takeIf(allowed) }.distinct().takeIf { it.isNotEmpty() }
        } ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
    return PluginAudio(urls, bilibiliPage(bvid).toString())
}

internal fun Request.Builder.biliAudioHeaders(audio: PluginAudio) =
    header("Referer", audio.referer).header("User-Agent", userAgent).header("Accept-Encoding", "identity")

/** Consume the entire body while the network call is still cancellable. */
internal suspend fun <T> OkHttpClient.consume(request: Request, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!continuation.isActive) return
                    val result = runCatching { read(it) }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            }
        })
    }

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())
private fun JsonObject.array(key: String): List<JsonElement> = (get(key) as? JsonArray).orEmpty()

private fun durationMs(text: String): Long = text.split(':').fold(0L) { sec, field ->
    (sec * 60 + (field.toLongOrNull()?.coerceIn(0, 5_000_000) ?: 0)).coerceAtMost(5_000_000)
} * 1000

private val tags = Regex("<[^>]{1,100}>")
private val entity = Regex("&(amp|lt|gt|quot|apos|nbsp|#[0-9]{1,7}|#x[0-9a-fA-F]{1,6});")
private fun plainTitle(s: String) = entity.replace(s.take(1024).replace(tags, "")) { m ->
    when (val code = m.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
            val n = if (code.startsWith("#x")) code.drop(2).toIntOrNull(16) else code.drop(1).toIntOrNull()
            n?.takeIf { Character.isValidCodePoint(it) && it !in 0xd800..0xdfff }
                ?.let { String(Character.toChars(it)) } ?: m.value
        }
    }
}.trim().take(250)
