package app.semplice.player.script

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private val hostName = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{1,62}""")

private fun publicName(name: String): Boolean =
    name.length <= 253 && hostName.matches(name) &&
        !name.endsWith(".local") && !name.endsWith(".localhost") && !name.endsWith(".internal")

internal fun validDomainPattern(pattern: String): Boolean {
    val name = pattern.removePrefix("*.")
    return publicName(name) && (!pattern.startsWith("*.") || "https://$name/".toHttpUrl().topPrivateDomain() != null)
}

private fun publicUrl(url: HttpUrl) = url.isHttps && url.username.isEmpty() &&
    url.password.isEmpty() && publicName(url.host)

internal fun pluginNetworkUrl(url: String, domains: List<String>): HttpUrl = url.toHttpUrl().also { target ->
    require(publicUrl(target) && domains.any { pattern ->
        if (pattern.startsWith("*.")) target.host.endsWith(pattern.drop(1)) else target.host == pattern
    }) { "domain" }
}

// Reject non-public and translated addresses in the resolver that OkHttp actually connects to.
// IP literals are blocked separately because they can bypass DNS altogether.
internal fun publicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
        address.isLoopbackAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val a = bytes[0].toInt() and 255
    val b = bytes[1].toInt() and 255
    val c = bytes[2].toInt() and 255
    if (bytes.size == 16) {
        // Global unicast. Exclude IPv4 transition mechanisms and documentation addresses.
        return a in 32..63 && !(a == 32 && (b == 2 || b == 1 &&
            (c == 0 || c == 13 && bytes[3].toInt() and 255 == 184)))
    }
    return a in 1..223 && !(a == 100 && b in 64..127) &&
        !(a == 192 && (b == 0 && c in setOf(0, 2) || b == 88 && c == 99)) &&
        !(a == 198 && (b in 18..19 || b == 51 && c == 100)) && !(a == 203 && b == 0 && c == 113)
}

private val networkClient by lazy {
    OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (!publicName(hostname)) throw UnknownHostException("domain")
                return Dns.SYSTEM.lookup(hostname).also { addresses ->
                    if (addresses.isEmpty() || addresses.any { !publicAddress(it) }) throw UnknownHostException("address")
                }
            }
        })
        .addInterceptor { chain ->
            if (!publicUrl(chain.request().url)) throw IOException("domain")
            chain.proceed(chain.request())
        }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
}

internal fun safeNetworkClient(): OkHttpClient = networkClient

internal fun InputStream.bounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buf = ByteArray(16384)
    while (true) {
        val n = read(buf)
        if (n == -1) return output.toByteArray()
        if (n <= 0) throw IOException("No progress while reading a plugin response")
        require(n <= limit - output.size()) { "size" }
        output.write(buf, 0, n)
    }
}

private data class Fetch(val redirect: HttpUrl? = null, val payload: ByteArray? = null)

private suspend fun fetch(url: HttpUrl): Fetch = suspendCancellableCoroutine { continuation ->
    val call = networkClient.newCall(Request.Builder().url(url).build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching {
                response.use {
                    if (it.isRedirect) Fetch(redirect = requireNotNull(it.header("Location")?.let(url::resolve)))
                    else {
                        if (it.code != 200) throw IOException("http_${it.code}")
                        require(it.body.contentLength() <= MAX_PACKAGE_BYTES) { "size" }
                        Fetch(payload = it.body.byteStream().bounded(MAX_PACKAGE_BYTES))
                    }
                }
            })
        }
    })
}

internal suspend fun downloadPackage(url: String): ByteArray {
    var target = url.trim().toHttpUrl()
    repeat(6) {
        require(publicUrl(target)) { "domain" }
        val result = fetch(target)
        result.payload?.let { return it }
        target = requireNotNull(result.redirect)
    }
    throw IOException("redirect")
}
