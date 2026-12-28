package app.semplice.player.script

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.semplice.player.BuildConfig
import app.semplice.player.plugins.consume
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import okhttp3.*

private val endpoints = mapOf(
    "itunes.apple.com" to "/search",
    "musicbrainz.org" to "/ws/2/recording",
    "api.deezer.com" to "/search",
    "lrclib.net" to "/api/search",
)

internal fun catalogEndpoint(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        url.fragment == null && url.toString().length <= 8192 &&
        (endpoints[url.host] == url.encodedPath ||
            (url.host == "lrclib.net" && Regex("/api/get/[0-9]{1,20}").matches(url.encodedPath)))

/** Only the publisher's signed search calls may use the VPN-bound DNS path.
 * Media URLs, artwork, package files and arbitrary plugin requests keep the normal resolver. */
internal fun sourceLookup(id: String, signed: Boolean, method: String, url: HttpUrl): Boolean {
    if (!signed || !url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.fragment != null || url.toString().length > 8192) return false
    val path = url.encodedPath
    return when (id) {
        "bilibili" -> method == "GET" && url.host == "api.bilibili.com" &&
            path in setOf("/x/web-interface/search/type", "/x/web-interface/view")
        "youtube" -> url.host == "www.youtube.com" && when (method) {
            "GET" -> path == "/results" || path == "/oembed"
            "POST" -> path == "/youtubei/v1/search"
            else -> false
        }
        "online-lyrics" -> method == "GET" && when (url.host) {
            "lrclib.net" -> path == "/api/search"
            "lyrics.kugou.com", "itunes.apple.com" -> path == "/search"
            "u.y.qq.com" -> path == "/cgi-bin/musicu.fcg"
            else -> false
        }
        else -> false
    }
}

private fun archive(host: String) = host == "archive.org" || host.endsWith(".archive.org")
internal fun catalogImage(url: HttpUrl) = url.isHttps && url.port == 443 &&
    url.username.isEmpty() && url.password.isEmpty() && (url.host == "coverartarchive.org" ||
    archive(url.host) || url.host.endsWith(".mzstatic.com") || url.host.endsWith(".dzcdn.net"))

internal fun coverRedirect(original: HttpUrl, next: HttpUrl): HttpUrl {
    val safe = if (original.host == "coverartarchive.org" && !next.isHttps && next.port == 80 &&
        (archive(next.host) || next.host == original.host)) next.newBuilder().scheme("https").port(443).build()
        else next
    require(catalogImage(safe)) { "redirect" }
    return safe
}

// Never return rejected records to OkHttp, even when a DNS response is mixed.
// Synthetic addresses are usable ONLY with a socket and DNS lookup bound to the
// same active VPN, for signed metadata requests to the fixed endpoints above.
internal fun catalogAddresses(records: List<InetAddress>, vpn: Boolean): List<InetAddress> {
    val external = records.filter(::publicAddress)
    if (external.isNotEmpty()) return external
    if (records.isEmpty()) throw UnknownHostException("dns")
    if (vpn && records.all {
        val bytes = it.address
        bytes.size == 4 && bytes[0].toInt() and 255 == 198 && bytes[1].toInt() and 255 in 18..19
    }) return records
    throw UnknownHostException("address")
}

internal fun catalogRetryMillis(status: Int, header: String?, now: Long = System.currentTimeMillis()): Long? {
    if (status !in setOf(408, 429, 500, 502, 503, 504)) return null
    if (header == null) return if (status == 429) 1500L else 450L
    val seconds = header.trim().toLongOrNull()
    val wait = if (seconds != null) {
        if (seconds !in 0..3) return null
        seconds * 1000
    } else runCatching {
        ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now
    }.getOrNull() ?: return null
    // Longer backoffs belong to a future user-initiated search.
    return wait.coerceAtLeast(250L).takeIf { it <= 3000L }
}

internal fun catalogText(bytes: ByteArray): String =
    bytes.decodeToString(throwOnInvalidSequence = true).checkScriptNesting()

internal fun catalogError(error: Exception): String = when (error) {
    is java.nio.charset.CharacterCodingException -> "invalid"
    is SSLException -> "tls"
    is UnknownHostException -> if (error.message == "address") "address" else "dns"
    is InterruptedIOException -> "timeout"
    is IllegalArgumentException -> when (error.message) {
        "size" -> "size"
        "invalid" -> "invalid"
        else -> "redirect"
    }
    else -> "connection"
}

/** Capture the route of one HTTP attempt, including whether the active network is a VPN. */
internal class CatalogRoute(val vpn: Network?, private val current: () -> Boolean) {
    fun verify() {
        if (!current()) throw IOException("network_changed")
    }
}

private class CatalogConnections(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private fun vpn(network: Network?): Boolean = network != null &&
        connectivity?.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

    fun capture(): CatalogRoute {
        val network = connectivity?.activeNetwork
        val useVpn = vpn(network)
        return CatalogRoute(network.takeIf { useVpn }) {
            connectivity?.activeNetwork == network && vpn(network) == useVpn
        }
    }
}

/** Fixed metadata endpoints. General plugin downloads never use this resolver. */
internal class CatalogTransport(http: OkHttpClient, private val captureRoute: () -> CatalogRoute) {
    constructor(context: Context) : this(safeNetworkClient(), CatalogConnections(context)::capture)

    private val slots = Semaphore(4)
    private val musicBrainz = Mutex()
    private var lastMusicBrainz = 0L
    private val base = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()

    private fun client(route: CatalogRoute): OkHttpClient {
        val builder = base.newBuilder()
        route.vpn?.let { builder.socketFactory(it.socketFactory) }
        return builder.dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                route.verify()
                val addresses = if (route.vpn != null) route.vpn.getAllByName(hostname).toList()
                    else Dns.SYSTEM.lookup(hostname)
                route.verify()
                return catalogAddresses(addresses, route.vpn != null)
            }
        }).build()
    }

    suspend fun lookup(
        id: String, signed: Boolean, request: Request, domains: List<String>, valid: () -> Boolean,
    ): Pair<JsonObject, ByteArray> {
        fun failed(reason: String) = buildJsonObject {
            put("status", 0)
            put("error", reason)
            putJsonObject("headers") {}
        } to byteArrayOf()
        val origin = pluginNetworkUrl(request.url.toString(), domains)
        require(sourceLookup(id, signed, request.method, origin)) { "domain" }
        require((request.body?.contentLength() ?: 0) in 0L..65536L) { "size" }
        return withTimeoutOrNull(18_000L) {
            slots.withPermit {
                var url = origin
                var retried = false
                var redirects = 0
                // Initial request, at most three redirects and one transient retry.
                repeat(5) {
                    if (!valid()) throw MissingPluginAccess("network")
                    val route = captureRoute()
                    val result = try {
                        val reply = client(route).consume(request.newBuilder().url(url).build()) { response ->
                            val bytes = if (response.isSuccessful) response.body.byteStream().bounded(8 * 1024 * 1024)
                                else byteArrayOf()
                            Reply(response.code, response.header("Location"), response.header("Retry-After"), bytes)
                        }
                        route.verify()
                        reply
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        val code = catalogError(e)
                        if (retried || request.method != "GET" || code !in setOf("connection", "timeout", "dns"))
                            return@withPermit failed(code)
                        retried = true
                        delay(450)
                        return@repeat
                    }
                    if (!valid()) throw MissingPluginAccess("network")
                    if (result.code in setOf(301, 302, 303, 307, 308)) {
                        val next = result.next?.let(url::resolve)
                        if (request.method != "GET" || ++redirects > 3 || next == null || next.host != origin.host ||
                            next.encodedPath != origin.encodedPath || !sourceLookup(id, signed, request.method, next))
                            return@withPermit failed("redirect")
                        url = pluginNetworkUrl(next.toString(), domains)
                        return@repeat
                    }
                    // A rate limit or verification page needs a user decision. Never retry those responses.
                    if (!retried && request.method == "GET" && result.code in setOf(408, 500, 502, 503, 504)) {
                        val wait = catalogRetryMillis(result.code, result.retry)
                        if (wait != null) {
                            retried = true
                            delay(wait)
                            return@repeat
                        }
                    }
                    return@withPermit buildJsonObject {
                        put("status", result.code)
                        putJsonObject("headers") {
                            result.retry?.take(128)?.let { put("retry-after", it) }
                        }
                    } to result.bytes
                }
                failed("connection")
            }
        } ?: failed("timeout")
    }

    private suspend fun throttle(url: HttpUrl) {
        if (url.host != "musicbrainz.org") return
        musicBrainz.withLock {
            val wait = 1100L - (android.os.SystemClock.elapsedRealtime() - lastMusicBrainz)
            if (wait > 0) delay(wait)
            lastMusicBrainz = android.os.SystemClock.elapsedRealtime()
        }
    }

    private data class Reply(val code: Int, val next: String?, val retry: String?, val bytes: ByteArray)

    private suspend fun fetch(origin: HttpUrl, domains: List<String>, image: Boolean, valid: () -> Boolean): Reply {
        var url = origin
        repeat(5) {
            if (!valid()) throw MissingPluginAccess("network")
            throttle(url)
            if (!valid()) throw MissingPluginAccess("network")
            val route = captureRoute()
            val http = client(route)
            val request = Request.Builder().url(url)
                .header("Accept", if (image) "image/*" else "application/json")
                .header("User-Agent", "Semplice/" + BuildConfig.VERSION_NAME + " (Android; https://github.com/hair-0/Semplice)")
                .build()
            val reply = http.consume(request) { response ->
                val bytes = if (response.code == 200) response.body.byteStream()
                    .bounded(if (image) MAX_PACKAGE_BYTES else 768 * 1024) else byteArrayOf()
                Reply(response.code, response.header("Location"), response.header("Retry-After"), bytes)
            }
            if (!valid()) throw MissingPluginAccess("network")
            route.verify()
            if (reply.code !in setOf(301, 302, 303, 307, 308)) return reply
            val next = requireNotNull(reply.next?.let(url::resolve)) { "redirect" }
            val checked = if (image) coverRedirect(origin, next) else next.also {
                require(catalogEndpoint(it) && it.host == origin.host) { "redirect" }
            }
            url = pluginNetworkUrl(checked.toString(), domains)
        }
        throw IllegalArgumentException("redirect")
    }

    suspend fun image(url: HttpUrl, domains: List<String>, valid: () -> Boolean): ByteArray = slots.withPermit {
        require(catalogImage(url)) { "domain" }
        val reply = fetch(url, domains, true, valid)
        if (reply.code != 200) throw IOException("image")
        reply.bytes
    }

    private suspend fun query(url: HttpUrl, domains: List<String>, valid: () -> Boolean): JsonObject {
        fun failure(code: String) = buildJsonObject { put("status", 0); put("error", code) }
        return withTimeoutOrNull(14_000L) {
            repeat(2) { attempt ->
                try {
                    val response = slots.withPermit { fetch(url, domains, false, valid) }
                    val wait = catalogRetryMillis(response.code, response.retry)
                    if (attempt == 0 && wait != null) delay(wait)
                    else return@withTimeoutOrNull buildJsonObject {
                        put("status", response.code)
                        put("body", catalogText(response.bytes))
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (denied: MissingPluginAccess) {
                    throw denied
                } catch (e: Exception) {
                    val issue = catalogError(e)
                    if (attempt == 0 && issue in setOf("connection", "timeout", "dns")) delay(400)
                    else return@withTimeoutOrNull failure(issue)
                }
            }
            failure("connection")
        } ?: failure("timeout")
    }

    private fun requests(input: JsonObject, domains: List<String>): List<HttpUrl> {
        val urls = input.array("urls")
        require(urls.size in 1..3)
        val requests = urls.map { pluginNetworkUrl(it.jsonPrimitive.content, domains).also { url ->
            require(catalogEndpoint(url)) { "domain" }
        } }
        require(requests.distinctBy { it.host }.size == requests.size)
        return requests
    }

    suspend fun search(input: JsonObject, domains: List<String>, valid: () -> Boolean): JsonArray = coroutineScope {
        JsonArray(requests(input, domains).map { url -> async { query(url, domains, valid) } }.awaitAll())
    }

    private val cache = CatalogCache()
    fun clear() = cache.clear()

    /** Return a completion at a time. The script bridge is sequential but the requests run in parallel. */
    suspend fun progressive(input: JsonObject, domains: List<String>, output: kotlinx.coroutines.channels.SendChannel<JsonObject>,
                            valid: () -> Boolean) = coroutineScope {
        val urls = requests(input, domains)
        if (!valid()) throw MissingPluginAccess("network")
        val refresh = input.str("refresh") == "true"
        if (refresh) cache.refresh(urls)
        val generation = cache.generation
        urls.forEachIndexed { index, url ->
            launch {
                if (!valid()) throw MissingPluginAccess("network")
                val stored = if (refresh) null else cache.lookup(url, android.os.SystemClock.elapsedRealtime())
                val result = stored ?: query(url, domains, valid)
                if (!valid()) throw MissingPluginAccess("network")
                if (stored == null) cache.remember(url, result, android.os.SystemClock.elapsedRealtime(), generation)
                currentCoroutineContext().ensureActive()
                if (!valid()) throw MissingPluginAccess("network")
                output.send(buildJsonObject {
                    put("index", index); put("result", result); put("cached", stored != null)
                })
            }
        }
    }
}
