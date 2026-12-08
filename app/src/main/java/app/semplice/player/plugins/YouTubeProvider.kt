package app.semplice.player.plugins

import java.io.IOException
import android.util.LruCache
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val YOUTUBE_ID = "youtube"
private val videoId = Regex("[A-Za-z0-9_-]{11}")
internal fun youtubeTrackId(source: String, track: String) = if (source == track && videoId.matches(source))
    PluginTrackId(YOUTUBE_ID, source, track) else null
internal fun youtubePage(id: String) = "https://www.youtube.com/watch".toHttpUrl().newBuilder().addQueryParameter("v", id).build()
internal fun youtubeMedia(url: HttpUrl) = url.isHttps && url.port == 443 && url.username.isEmpty() &&
    url.password.isEmpty() && url.host.endsWith(".googlevideo.com")

private fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.rich(key: String): String {
    val obj = get(key) as? JsonObject ?: return ""
    return obj.value("simpleText").ifBlank {
        (obj["runs"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().joinToString("") { it.value("text") }
    }
}

internal class YouTubeProvider(private val enabled: suspend () -> Boolean, client: OkHttpClient = OkHttpClient()) : PluginSearchProvider {
    override val providerId = YOUTUBE_ID
    private val http = client.newBuilder().followSslRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val base = "https://www.youtube.com".toHttpUrl()
    private data class Cursor(val token: String, val clientVersion: String)
    private val cursors = LruCache<String, Cursor>(40)
    private val hits = LruCache<String, PluginSearchResult>(200)

    private suspend fun body(request: Request): String {
        if (!enabled()) throw PluginFailure(PluginIssue.DISABLED)
        val query = request.newBuilder().header("Accept-Language", "en-US,en;q=0.8")
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36").build()
        return http.consume(query) { response ->
            when (response.code) {
                429 -> throw PluginFailure(PluginIssue.LIMIT)
                401, 403 -> throw PluginFailure(PluginIssue.RESTRICTED)
                !in 200..299 -> throw IOException("YouTube HTTP " + response.code)
            }
            if (response.body.source().request(5_242_881L)) throw PluginFailure(PluginIssue.PROTOCOL)
            response.body.string()
        }
    }

    override suspend fun search(keyword: String, page: Int): PluginSearchPage {
        val term = keyword.trim().take(250)
        if (term.isEmpty() || page !in 1..100) return PluginSearchPage(emptyList(), null)
        val address = term.toHttpUrlOrNull()
        val direct = when (address?.host) {
            "www.youtube.com", "youtube.com", "m.youtube.com" -> address.queryParameter("v") ?: address.pathSegments.last()
            "youtu.be" -> address.pathSegments.firstOrNull()
            else -> null
        }
        if (direct != null && videoId.matches(direct)) {
            val track = tracks(direct).single()
            return PluginSearchPage(listOf(PluginSearchResult(direct, track.title, track.artist, artwork = track.artwork)), null)
        }
        val version: String
        val json = if (page == 1) {
            val html = body(Request.Builder().url(base.newBuilder().addPathSegment("results").addQueryParameter("search_query", term).build()).build())
            version = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1).orEmpty()
            embeddedYoutubeObject(html, "ytInitialData") ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        } else {
            val cursor = cursors.get("$term/$page") ?: return PluginSearchPage(emptyList(), null)
            version = cursor.clientVersion
            val data = buildJsonObject {
                putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", version) } }
                put("continuation", cursor.token)
            }
            Json.parseToJsonElement(body(Request.Builder().url(base.resolve("/youtubei/v1/search")!!)
                .post(data.toString().toRequestBody("application/json".toMediaType())).build()))
        }
        val rows = linkedMapOf<String, PluginSearchResult>()
        var next: String? = null
        fun visit(node: JsonElement) {
            when (node) {
                is JsonArray -> node.forEach(::visit)
                is JsonObject -> {
                    val v = node["videoRenderer"] as? JsonObject ?: node["compactVideoRenderer"] as? JsonObject
                    if (v != null) {
                        val id = v.value("videoId")
                        val title = v.rich("title")
                        if (videoId.matches(id) && title.isNotBlank()) {
                            val seconds = v.rich("lengthText").split(':').fold(0L) { s, n -> s * 60 + (n.toLongOrNull() ?: 0) }
                            val hit = PluginSearchResult(id, title, v.rich("ownerText").ifBlank { v.rich("longBylineText") },
                                seconds * 1000, "https://i.ytimg.com/vi/$id/hqdefault.jpg".toHttpUrl())
                            hits.put(id, hit)
                            rows[id] = hit
                        }
                    } else {
                        (node["continuationCommand"] as? JsonObject)?.value("token")?.let { next = it }
                        node.values.forEach(::visit)
                    }
                }
                else -> Unit
            }
        }
        visit(json)
        val nextPage = next?.takeIf { it.isNotBlank() && version.isNotBlank() && rows.isNotEmpty() }?.let {
            cursors.put("$term/" + (page + 1), Cursor(it, version)); page + 1
        }
        return PluginSearchPage(rows.values.toList(), nextPage)
    }

    override suspend fun tracks(sourceId: String): List<PluginTrack> {
        val id = youtubeTrackId(sourceId, sourceId) ?: throw PluginFailure(PluginIssue.INVALID)
        val page = youtubePage(sourceId)
        val hit = hits.get(sourceId) ?: run {
            val url = base.newBuilder().addPathSegment("oembed").addQueryParameter("url", page.toString())
                .addQueryParameter("format", "json").build()
            val row = Json.parseToJsonElement(body(Request.Builder().url(url).build())).jsonObject
            PluginSearchResult(sourceId, row.value("title"), row.value("author_name"),
                artwork = "https://i.ytimg.com/vi/$sourceId/hqdefault.jpg".toHttpUrl())
        }
        return listOf(PluginTrack(id, hit.title, hit.artist, "", hit.durationMs, 1, page, hit.artwork))
    }

    private suspend fun publicPlayer(html: String, id: String, first: JsonObject): JsonObject {
        val status = (first["playabilityStatus"] as? JsonObject)?.value("status")
        if (status != "OK" || audioUrls(first).isNotEmpty()) return first
        val version = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1) ?: return first
        val data = buildJsonObject {
            put("videoId", id)
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", version) } }
        }
        val request = Request.Builder().url(base.resolve("/youtubei/v1/player")!!).header("Origin", base.toString().trimEnd('/'))
            .header("Referer", youtubePage(id).toString()).post(data.toString().toRequestBody("application/json".toMediaType())).build()
        return Json.parseToJsonElement(body(request)).jsonObject
    }

    override suspend fun resolveAudio(id: PluginTrackId): PluginAudio {
        require(youtubeTrackId(id.sourceId, id.trackId) == id)
        val page = youtubePage(id.sourceId)
        val html = body(Request.Builder().url(page).build())
        val first = embeddedYoutubeObject(html, "ytInitialPlayerResponse") ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val reply = publicPlayer(html, id.sourceId, first)
        val status = (reply["playabilityStatus"] as? JsonObject)?.value("status")
        if (status != "OK") throw PluginFailure(if (status == "LOGIN_REQUIRED") PluginIssue.RESTRICTED else PluginIssue.UNAVAILABLE)
        val urls = audioUrls(reply)
        if (urls.isEmpty()) throw PluginFailure(PluginIssue.UNAVAILABLE)
        return PluginAudio(urls, page.toString())
    }
}

internal fun audioUrls(reply: JsonObject): List<HttpUrl> {
    val data = reply["streamingData"] as? JsonObject ?: return emptyList()
    return (data["adaptiveFormats"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .filter { it.value("mimeType").startsWith("audio/") }
        .sortedWith(compareByDescending<JsonObject> { it.value("mimeType").startsWith("audio/mp4") }
            .thenByDescending { it.value("bitrate").toIntOrNull() ?: 0 })
        .mapNotNull { format ->
            val direct = format.value("url").toHttpUrlOrNull()
            val params = if (direct == null) ("https://www.youtube.com/?" + format.value("signatureCipher").ifBlank { format.value("cipher") }).toHttpUrlOrNull() else null
            val url = direct ?: params?.takeIf { it.queryParameter("s") == null }?.queryParameter("url")?.toHttpUrlOrNull()?.let { base ->
                val sig = params.queryParameter("sig") ?: params.queryParameter("signature")
                if (sig != null) base.newBuilder().addQueryParameter(params.queryParameter("sp") ?: "signature", sig).build() else base
            }
            url?.takeIf(::youtubeMedia)
        }.distinct()
}

/** Parse only the JSON assignment; watch pages can contain nested braces and escaped quotes. */
internal fun embeddedYoutubeObject(html: String, name: String): JsonObject? {
    val assignment = Regex("""(?:var\s+|window\[\x22)?""" + Regex.escape(name) + """(?:\x22\])?\s*=\s*\{""").find(html) ?: return null
    val start = assignment.range.last
    var depth = 0
    var quoted = false
    var escape = false
    for (i in start until html.length) {
        val c = html[i]
        if (quoted) {
            if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') quoted = false
        } else when (c) {
            '"' -> quoted = true
            '{' -> depth++
            '}' -> if (--depth == 0) return runCatching { Json.parseToJsonElement(html.substring(start, i + 1)).jsonObject }.getOrNull()
        }
    }
    return null
}
