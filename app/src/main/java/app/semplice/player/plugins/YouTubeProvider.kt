package app.semplice.player.plugins

import java.io.IOException
import android.util.LruCache
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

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

private fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal data class PublicStreamConfig(val endpoint: HttpUrl, val request: String)

internal fun JsonObject.publicStreamConfig(): PublicStreamConfig? {
    val stream = this["streamingData"] as? JsonObject ?: return null
    val endpoint = stream.value("serverAbrStreamingUrl").toHttpUrlOrNull()
        ?.takeIf { youtubeMedia(it) && !expiredYoutubeMedia(it) } ?: return null
    val player = this["playerConfig"] as? JsonObject ?: return null
    val media = player["mediaCommonConfig"] as? JsonObject ?: return null
    val config = media["mediaUstreamerRequestConfig"] as? JsonObject ?: return null
    val request = config.value("videoPlaybackUstreamerConfig").takeIf(String::isNotBlank) ?: return null
    return PublicStreamConfig(endpoint, request)
}

private fun JsonObject.rich(key: String): String {
    val obj = get(key) as? JsonObject ?: return ""
    return obj.value("simpleText").ifBlank {
        (obj["runs"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().joinToString("") { it.value("text") }
    }
}

internal class YouTubeProvider(private val enabled: suspend () -> Boolean, client: OkHttpClient = OkHttpClient(), private val sabr: PublicSabr? = null,
    private val diagnostics: app.semplice.player.data.LocalLog? = null) : PluginSearchProvider {
    override val providerId = YOUTUBE_ID
    private val http = client.newBuilder().followSslRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    // Watch pages may include several MiB of metadata. Keep the normal idle read
    // deadline and cancellation while allowing a slow, active transfer to finish.
    private val watch = http.newBuilder().callTimeout(75, TimeUnit.SECONDS).build()
    private val base = "https://www.youtube.com".toHttpUrl()
    private data class WebClient(val version: String, val learnedAt: Long)
    @Volatile private var searchClient: WebClient? = null
    private val cursors = LruCache<String, YoutubeCursor>(40)
    private val hits = LruCache<String, PluginSearchResult>(200)

    private suspend fun body(request: Request): String {
        if (!enabled()) throw PluginFailure(PluginIssue.DISABLED)
        val query = request.newBuilder().header("Accept-Language", "en-US,en;q=0.8")
            .header("User-Agent", YOUTUBE_USER_AGENT).build()
        val transport = if (request.url.encodedPath == "/watch") watch else http
        return transport.consume(query) { response ->
            when (response.code) {
                429 -> throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = retryAfterMillis(response.header("Retry-After")))
                401, 403 -> throw PluginFailure(PluginIssue.RESTRICTED)
                400 -> if (request.url.encodedPath == "/youtubei/v1/search") throw PluginFailure(PluginIssue.PROTOCOL)
                    else throw IOException("YouTube HTTP 400")
                !in 200..299 -> throw IOException("YouTube HTTP " + response.code)
            }
            if (response.body.source().request(5_242_881L)) throw PluginFailure(PluginIssue.PROTOCOL)
            response.body.string()
        }
    }

    override suspend fun search(keyword: String, page: Int): PluginSearchPage = withContext(Dispatchers.Default) {
        searchPage(keyword, page, null)
    }

    internal suspend fun next(term: String, page: Int, cursor: YoutubeCursor): PluginSearchPage =
        withContext(Dispatchers.Default) { searchPage(term, page, cursor) }

    private suspend fun searchPage(keyword: String, page: Int, continuation: YoutubeCursor?): PluginSearchPage {
        val term = keyword.trim().take(250)
        if (term.isEmpty() || page !in 1..100) return PluginSearchPage(emptyList(), null)
        val address = term.toHttpUrlOrNull()
        val parts = address?.pathSegments.orEmpty().filter(String::isNotEmpty)
        val direct = when (address?.host) {
            "www.youtube.com", "youtube.com", "m.youtube.com", "music.youtube.com" -> when {
                parts == listOf("watch") -> address.queryParameter("v")
                parts.size == 2 && parts.first() in setOf("shorts", "embed", "live") -> parts.last()
                else -> null
            }
            "youtu.be" -> parts.singleOrNull()
            else -> null
        }
        if (address != null && (address.scheme != "https" || address.port != 443 || address.username.isNotEmpty() || address.password.isNotEmpty() || direct == null || !videoId.matches(direct))) throw PluginFailure(PluginIssue.INVALID)
        if (direct != null) {
            val track = tracks(direct).single()
            return PluginSearchPage(listOf(PluginSearchResult(direct, track.title, track.artist, track.durationMs, track.artwork)), null)
        }
        if (page > 1) {
            val cursor = continuation ?: cursors.get("${searchKey(term)}/$page") ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
            if (cursor.owner != searchKey(term) || cursor.page != page) throw PluginFailure(PluginIssue.PROTOCOL)
            val json = searchJson(cursor.clientVersion, "continuation", cursor.token)
            return feed(term, page, cursor.clientVersion, json, cursor.token)
        }
        val known = searchClient
        if (known != null && System.nanoTime() - known.learnedAt < TimeUnit.HOURS.toNanos(6)) {
            try {
                return feed(term, page, known.version, searchJson(known.version, "query", term))
            } catch (e: PluginFailure) {
                // A changed web schema/client version can be refreshed from the public results page.
                if (e.issue != PluginIssue.PROTOCOL) throw e
            }
        }
        val html = body(Request.Builder().url(youtubeSearchPage(term)).build())
        val version = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1).orEmpty()
        val json = embeddedYoutubeObject(html, "ytInitialData") ?: throw PluginFailure(PluginIssue.PROTOCOL)
        val result = feed(term, page, version, json)
        searchClient = version.takeIf { it.isNotBlank() }?.let { WebClient(it, System.nanoTime()) }
        return result
    }

    private suspend fun searchJson(version: String, field: String, value: String): JsonElement {
        val data = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", version) } }
            put(field, value)
        }
        val text = body(Request.Builder().url(base.resolve("/youtubei/v1/search")!!)
            .post(data.toString().toRequestBody("application/json".toMediaType())).build())
        return try { Json.parseToJsonElement(text) }
        catch (e: kotlinx.serialization.SerializationException) { throw PluginFailure(PluginIssue.PROTOCOL, e) }
    }

    private fun feed(term: String, page: Int, version: String, json: JsonElement, previous: String? = null): PluginSearchPage {
        val (rows, next) = readYoutubeSearch(json)
        rows.forEach { hits.put(it.sourceId, it) }
        val cursor = next?.takeIf { it != previous && version.isNotBlank() && rows.isNotEmpty() && page < 100 }?.let {
            YoutubeCursor(searchKey(term), page + 1, it, version)
        }
        cursor?.let { cursors.put("${it.owner}/${it.page}", it) }
        return PluginSearchPage(rows, cursor?.page).also { it.youtubeCursor = cursor }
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
        if (status != "OK" || audioUrls(first).any { !expiredYoutubeMedia(it) }) return first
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
        if (!enabled()) throw PluginFailure(PluginIssue.DISABLED)
        sabr?.cachedAudio(id.sourceId)?.let { return it }
        val page = youtubePage(id.sourceId)
        val html = try { body(Request.Builder().url(page).build()) }
            catch (e: PluginFailure) { diagnostics?.event("youtube_audio", "watch_" + e.issue.name); throw e }
        val first = embeddedYoutubeObject(html, "ytInitialPlayerResponse") ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val advertised = first["streamingData"] as? JsonObject
        val reply = if (sabr != null && first.publicStreamConfig() != null &&
            advertised?.preferredAudioFormats()?.isNotEmpty() == true) first else publicPlayer(html, id.sourceId, first)
        val status = (reply["playabilityStatus"] as? JsonObject)?.value("status")
        if (status != "OK") {
            diagnostics?.event("youtube_audio", if (status == "LOGIN_REQUIRED") "source_login_required" else "not_playable")
            throw PluginFailure(if (status == "LOGIN_REQUIRED") PluginIssue.RESTRICTED else PluginIssue.UNAVAILABLE)
        }
        val details = reply["videoDetails"] as? JsonObject
        if (details?.value("videoId")?.takeIf(String::isNotBlank)?.let { it != id.sourceId } == true)
            throw PluginFailure(PluginIssue.PROTOCOL)
        val urls = audioUrls(reply).filterNot { expiredYoutubeMedia(it) }
        if (urls.isEmpty()) {
            val version = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
            if (sabr != null && !version.isNullOrBlank()) return sabr.audio(id.sourceId, reply, version)
            throw PluginFailure(PluginIssue.UNAVAILABLE)
        }
        return PluginAudio(urls, page.toString())
    }
}

/** The primary search feed owns the continuation. Shelves and the sidebar have independent cursors. */
internal fun readYoutubeSearch(json: JsonElement): Pair<List<PluginSearchResult>, String?> {
    fun JsonObject.obj(name: String) = this[name] as? JsonObject
    val root = json as? JsonObject ?: throw PluginFailure(PluginIssue.PROTOCOL)
    val contents = root.obj("contents")
    val primary = contents?.obj("twoColumnSearchResultsRenderer")?.obj("primaryContents") ?: contents
    val actions = listOf("onResponseReceivedCommands", "onResponseReceivedActions").flatMap { (root[it] as? JsonArray).orEmpty() }
    val sections = primary?.obj("sectionListRenderer")?.get("contents") as? JsonArray
        ?: actions.filterIsInstance<JsonObject>().firstNotNullOfOrNull {
            it.obj("appendContinuationItemsAction")?.takeIf { action ->
                action.value("targetId") in setOf("", "search-feed")
            }?.get("continuationItems") as? JsonArray
        } ?: throw PluginFailure(PluginIssue.PROTOCOL)
    val rows = linkedMapOf<String, PluginSearchResult>()
    var explicitlyEmpty = false
    fun JsonObject.items(key: String) = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    fun JsonObject.firstText(key: String) = obj(key)?.value("content").orEmpty().ifBlank { rich(key) }
    fun duration(label: String): Long {
        if (!label.matches(Regex("""[0-9]{1,3}(:[0-9]{2}){1,2}"""))) return 0
        return label.split(':').fold(0L) { sec, field -> sec * 60 + field.toLong() } * 1000
    }
    fun lockup(video: JsonObject) {
        if (video.value("contentType") !in setOf("", "LOCKUP_CONTENT_TYPE_VIDEO")) return
        val id = video.value("contentId")
        if (!videoId.matches(id)) return
        val metadata = video.obj("metadata")?.obj("lockupMetadataViewModel") ?: return
        val title = metadata.firstText("title").trim()
        if (title.isEmpty()) return
        val byline = metadata.obj("metadata")?.obj("contentMetadataViewModel")?.items("metadataRows").orEmpty()
            .asSequence().flatMap { it.items("metadataParts") }.map { it.firstText("text") }
            .firstOrNull { it.isNotBlank() }.orEmpty()
        val overlay = video.obj("contentImage")?.obj("thumbnailViewModel")?.items("overlays").orEmpty()
        val seconds = overlay.asSequence().mapNotNull { it.obj("thumbnailOverlayBadgeViewModel") }
            .flatMap { it.items("thumbnailBadges") }.mapNotNull { it.obj("thumbnailBadgeViewModel") }
            .map { duration(it.value("text")) }.firstOrNull { it > 0 } ?: 0L
        rows.putIfAbsent(id, PluginSearchResult(id, title, byline, seconds,
            "https://i.ytimg.com/vi/$id/hqdefault.jpg".toHttpUrl()))
    }
    fun visit(item: JsonObject, depth: Int) {
        if (depth > 8) return
        if ("backgroundPromoRenderer" in item || "messageRenderer" in item) explicitlyEmpty = true
        item.obj("lockupViewModel")?.let(::lockup)
        val video = item.obj("videoRenderer") ?: item.obj("compactVideoRenderer") ?: item.obj("gridVideoRenderer")
        if (video != null) {
            val id = video.value("videoId")
            val title = video.rich("title")
            if (videoId.matches(id) && title.isNotBlank()) {
                rows.putIfAbsent(id, PluginSearchResult(id, title, video.rich("ownerText").ifBlank { video.rich("longBylineText") },
                    duration(video.rich("lengthText")), "https://i.ytimg.com/vi/$id/hqdefault.jpg".toHttpUrl()))
            }
        } else {
            val shelf = item.obj("shelfRenderer")?.obj("content")
            val list = shelf?.obj("verticalListRenderer") ?: shelf?.obj("horizontalListRenderer") ?: shelf?.obj("expandedShelfContentsRenderer")
            val children = item.obj("itemSectionRenderer")?.get("contents") as? JsonArray ?: list?.get("items") as? JsonArray
            children?.filterIsInstance<JsonObject>()?.forEach { visit(it, depth + 1) }
            item.obj("richItemRenderer")?.obj("content")?.let { visit(it, depth + 1) }
        }
    }
    val entries = sections.filterIsInstance<JsonObject>()
    entries.forEach { visit(it, 0) }
    val token = entries.firstNotNullOfOrNull { section ->
        section.obj("continuationItemRenderer")?.obj("continuationEndpoint")?.obj("continuationCommand")
            ?.takeIf { it.value("request") in setOf("", "CONTINUATION_REQUEST_TYPE_SEARCH") }?.value("token")?.takeIf { it.isNotBlank() }
    }
    // An unknown layout must never become a successful, cached empty result.
    if (rows.isEmpty() && !explicitlyEmpty) throw PluginFailure(PluginIssue.PROTOCOL)
    return rows.values.toList() to token
}

internal fun JsonObject.publicAudioFormat(): Boolean {
    fun emptyListField(key: String) = this[key].let { it == null || it is JsonArray && it.isEmpty() }
    return value("mimeType").startsWith("audio/") && emptyListField("drmFamilies") && emptyListField("licenseInfos") &&
        value("drmTrackType") in setOf("", "DRM_TRACK_TYPE_CLEAR")
}

internal fun JsonObject.preferredAudioFormats(): List<JsonObject> {
    val formats = (this["adaptiveFormats"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    return formats.filter { it.publicAudioFormat() }.sortedWith(
        compareBy<JsonObject> { (it["audioTrack"] as? JsonObject)?.value("audioIsDefault") == "false" }
            .thenBy { (it.value("audioChannels").toIntOrNull() ?: 2) > 2 }
            .thenBy {
                val mime = it.value("mimeType").lowercase()
                when {
                    mime == "audio/mp4" || mime.startsWith("audio/mp4;") && "mp4a" in mime -> 0
                    mime == "audio/webm" || mime.startsWith("audio/webm;") && "opus" in mime -> 1
                    else -> 2
                }
            }
            .thenBy { it.value("isDrc") == "true" || it.value("xtags").isNotEmpty() }
            .thenByDescending { it.value("bitrate").toIntOrNull() ?: 0 }
    )
}

internal fun audioUrls(reply: JsonObject): List<HttpUrl> {
    val data = reply["streamingData"] as? JsonObject ?: return emptyList()
    return data.preferredAudioFormats()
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
