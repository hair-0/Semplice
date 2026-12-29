package app.semplice.player.plugins

import app.semplice.player.script.PackageStore
import app.semplice.player.script.pluginNetworkUrl
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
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
private const val userAgent = "Mozilla/5.0"

internal enum class PluginIssue {
    INVALID, RESTRICTED, VERIFY, LIMIT, UNAVAILABLE, NETWORK, PROTOCOL, DISABLED, TIMEOUT, LOGIN, REGION, FILE_LIMIT
}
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

internal fun expiredMedia(url: HttpUrl, nowMs: Long = System.currentTimeMillis()): Boolean =
    expiredYoutubeMedia(url, nowMs) || (allowedBiliMedia(url) &&
        url.queryParameter("deadline")?.toLongOrNull()?.let { it > 0 && it <= nowMs / 1000 } == true)

/** A fresh access denial is final. Only stale URLs should prompt another resolution. */
internal fun mediaDenial(status: Int): PluginIssue? = when (status) {
    401 -> PluginIssue.LOGIN
    403 -> PluginIssue.RESTRICTED
    412 -> PluginIssue.VERIFY
    429 -> PluginIssue.LIMIT
    451 -> PluginIssue.REGION
    else -> null
}

/** Authorize the original plug-in and revision for each request, including redirects. */
internal fun PackageStore.mediaAllowed(audio: PluginAudio, grant: String, url: HttpUrl? = null): Boolean {
    val p = installed.value.firstOrNull { it.manifest.id == audio.providerId } ?: return false
    if (p.digest != audio.revision || "stream" !in p.manifest.capabilities ||
        "network" !in p.permissions || grant !in p.permissions ||
        grant == "downloads" && "download" !in p.manifest.capabilities ||
        !allowed(audio.providerId, audio.revision, grant)) return false
    return url == null || runCatching { pluginNetworkUrl(url.toString(), p.manifest.domains) }.isSuccess
}

internal fun biliMediaClient(
    client: OkHttpClient = OkHttpClient(),
    allowed: (HttpUrl) -> Boolean = ::allowedBiliMedia,
): OkHttpClient = client.newBuilder()
    .followRedirects(false).followSslRedirects(false)
    // Media3 may keep a single HTTP body open for the entire song.
    .callTimeout(0, TimeUnit.MILLISECONDS)
    .connectTimeout(12, TimeUnit.SECONDS).readTimeout(18, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        var request = chain.request()
        repeat(5) {
            if (!allowed(request.url)) throw PluginFailure(PluginIssue.UNAVAILABLE)
            val response = chain.proceed(request)
            if (!allowed(request.url)) {
                response.close()
                throw PluginFailure(PluginIssue.DISABLED)
            }
            if (response.code !in setOf(301, 302, 303, 307, 308)) return@addInterceptor response
            val next = response.use { it.header("Location")?.let(request.url::resolve) }
                ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
            request = request.newBuilder().url(next).build()
        }
        throw PluginFailure(PluginIssue.UNAVAILABLE)
    }.build()

internal fun PluginAudio.mediaAgent() = if (providerId == YOUTUBE_ID) YOUTUBE_USER_AGENT else userAgent

internal fun Request.Builder.biliAudioHeaders(audio: PluginAudio) =
    apply { if (audio.referer.isNotEmpty()) header("Referer", audio.referer) }
        .header("User-Agent", audio.mediaAgent()).header("Accept-Encoding", "identity")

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
