package app.semplice.player.updates

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class GitHubReleases(
    client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val latest: HttpUrl = "https://api.github.com/repos/hair-0/Semplice/releases/latest".toHttpUrl(),
    private val assetAllowed: (HttpUrl, String) -> Boolean = ::officialReleaseAsset,
    private val cdnAllowed: (HttpUrl) -> Boolean = ::officialReleaseCdn,
) : UpdateSource {
    // Check redirects before contacting each destination, rather than trusting arbitrary URLs.
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override suspend fun check(installed: InstalledVersion): ReleaseCheck {
        val abis = android.os.Build.SUPPORTED_ABIS.orEmpty().toList()
        return try { checkApi(installed, abis) }
        catch (cancel: CancellationException) { throw cancel }
        catch (failure: IOException) {
            if (latest.host != "api.github.com" || failure is UpdateFailure && failure.issue !in
                setOf(UpdateIssue.RATE_LIMITED, UpdateIssue.NETWORK)) throw failure
            try { checkWeb(installed, abis) }
            catch (cancel: CancellationException) { throw cancel }
            catch (bad: UpdateFailure) { if (bad.issue == UpdateIssue.NETWORK) throw failure else throw bad }
        }
    }

    private suspend fun checkApi(installed: InstalledVersion, abis: List<String>): ReleaseCheck {
        val document = execute(
            Request.Builder().url(latest)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2026-03-10")
                .header("User-Agent", "Semplice-Android")
                .build(),
        ) { response ->
            when (response.code) {
                404 -> null
                429 -> throw UpdateFailure(UpdateIssue.RATE_LIMITED)
                403 -> throw UpdateFailure(
                    if (response.header("X-RateLimit-Remaining") == "0" || response.header("Retry-After") != null) {
                        UpdateIssue.RATE_LIMITED
                    } else UpdateIssue.NETWORK,
                )
                200 -> {
                    val body = response.body.source()
                    if (body.request(MAX_RELEASE_BYTES + 1)) throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                    body.readUtf8()
                }
                else -> throw UpdateFailure(UpdateIssue.NETWORK)
            }
        } ?: return ReleaseCheck.NoRelease
        return try {
            readRelease(document, installed, assetAllowed, abis)
        } catch (missing: MissingDigest) {
            val sums = checksums(missing.assetUrl, missing.listUrl)
            readRelease(document, installed, assetAllowed, abis, sums)
        }
    }

    private suspend fun checkWeb(installed: InstalledVersion, abis: List<String>): ReleaseCheck {
        val root = "$RELEASES_PAGE/".toHttpUrl()
        val route = execute(Request.Builder().url(root.resolve("latest")!!).build()) { response ->
            if (response.code == 404) return@execute null
            response.header("Location")?.let(root::resolve)?.takeIf { url ->
                url.isHttps && url.host == root.host && url.port == 443 && url.encodedUsername.isEmpty() && url.encodedPassword.isEmpty() &&
                    url.pathSegments.size == 5 && url.pathSegments.take(4).map(String::lowercase) == listOf("hair-0", "semplice", "releases", "tag")
            } ?: throw UpdateFailure(UpdateIssue.NETWORK)
        } ?: return ReleaseCheck.NoRelease
        val tag = route.pathSegments.last()
        val stable = StableVersion.parse(tag.removePrefix("v"))
        if (stable == null && tag != "apk") return ReleaseCheck.NoRelease
        if (stable != null && !installed.precedes(stable)) return ReleaseCheck.Current
        val assetsPage = root.newBuilder().removePathSegment(root.pathSegments.lastIndex).addPathSegment("expanded_assets").addPathSegment(tag).build()
        val files = execute(Request.Builder().url(assetsPage).build()) { response ->
            if (!response.isSuccessful || response.body.source().request(MAX_RELEASE_BYTES + 1)) throw UpdateFailure(UpdateIssue.NETWORK)
            webAssets(response.body.string(), root, tag)
        }
        val version = stable ?: files.keys.mapNotNull(StableVersion::fromAsset).distinct().singleOrNull() ?: return ReleaseCheck.NoRelease
        if (!installed.precedes(version)) return ReleaseCheck.Current
        val names = abiAssets(version, abis)
        val name = names.firstOrNull(files::containsKey) ?: throw UpdateFailure(UpdateIssue.INCOMPATIBLE)
        val (address, hint) = files.getValue(name)
        val digest = hint ?: files["SHA256SUMS"]?.let { checksums(address, it.first)[name] }
            ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        var current = address
        repeat(6) {
            var redirect: HttpUrl? = null
            val size = execute(Request.Builder().url(current).head().build()) { response ->
                if (response.isRedirect) { redirect = response.header("Location")?.let(current::resolve); null }
                else if (response.isSuccessful) response.header("Content-Length")?.toLongOrNull() else null
            }
            if (size != null && size > 0) return ReleaseCheck.Available(UpdateOffer(version, address, size, digest.lowercase(), ""))
            current = redirect?.takeIf(cdnAllowed) ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        }
        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }

    private suspend fun checksums(apk: HttpUrl, list: HttpUrl): Map<String, String> {
        if (!assetAllowed(list, "SHA256SUMS") || list.pathSegments.dropLast(1) != apk.pathSegments.dropLast(1))
            throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        var url = list
        repeat(6) {
            var redirect: HttpUrl? = null
            val data = execute(Request.Builder().url(url).build()) { response ->
                if (response.isRedirect) {
                    redirect = response.header("Location")?.let(url::resolve)
                    null
                } else {
                    if (!response.isSuccessful || response.body.source().request(64 * 1024L + 1))
                        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                    response.body.string()
                }
            }
            if (data != null) return data.lineSequence().mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 2)
                if (parts.size == 2 && sha256Hex.matches(parts[0])) parts[1].removePrefix("*") to parts[0] else null
            }.toMap()
            url = redirect?.takeIf(cdnAllowed) ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        }
        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }

    override suspend fun download(offer: UpdateOffer, destination: File, progress: (Long) -> Unit) {
        val name = offer.download.pathSegments.last()
        if (!assetAllowed(offer.download, name)) throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        var current = offer.download
        var offset = destination.length()
        if (offset == offer.size) { progress(offset); return }
        if (offset > offer.size) offset = 0
        var restarted = false
        repeat(8) {
            val request = Request.Builder().url(current)
                .header("User-Agent", "Semplice-Android")
                .header("Accept-Encoding", "identity")
                .apply { if (offset > 0) header("Range", "bytes=$offset-") }
                .build()
            val next = execute(request) { response ->
                when (response.code) {
                    301, 302, 303, 307, 308 -> response.header("Location")?.let(current::resolve)
                        ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                    416 -> {
                        if (offset <= 0 || restarted) throw UpdateFailure(UpdateIssue.BAD_APK)
                        offset = 0
                        restarted = true
                        offer.download
                    }
                    200, 206 -> {
                        if (response.code == 206 && !validContinuation(offset, offer.size, response.header("Content-Range"))) {
                            if (offset <= 0 || restarted) throw UpdateFailure(UpdateIssue.BAD_APK)
                            offset = 0
                            restarted = true
                            return@execute offer.download
                        }
                        if (response.code == 200) offset = 0
                        val body = response.body
                        val advertisedLength = body.contentLength()
                        if (advertisedLength >= 0 && advertisedLength != offer.size - offset) {
                            throw UpdateFailure(UpdateIssue.BAD_APK)
                        }
                        val output = try {
                            Files.newOutputStream(destination.toPath(), StandardOpenOption.WRITE,
                                if (offset > 0) StandardOpenOption.APPEND else StandardOpenOption.TRUNCATE_EXISTING)
                        } catch (error: IOException) {
                            throw UpdateFailure(UpdateIssue.STORAGE, error)
                        }
                        output.use { file ->
                            val input = body.byteStream()
                            val buffer = ByteArray(64 * 1024)
                            var received = offset
                            var reported = offset
                            var lastReport = 0L
                            progress(offset)
                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break
                                if (count == 0) throw UpdateFailure(UpdateIssue.NETWORK)
                                if (count > offer.size - received) throw UpdateFailure(UpdateIssue.BAD_APK)
                                try {
                                    file.write(buffer, 0, count)
                                } catch (error: IOException) {
                                    throw UpdateFailure(UpdateIssue.STORAGE, error)
                                }
                                received += count
                                val now = System.nanoTime()
                                if (received - reported >= 256 * 1024 || lastReport == 0L || now - lastReport >= 300_000_000L) {
                                    reported = received
                                    lastReport = now
                                    progress(received)
                                }
                            }
                            if (received != offer.size) throw UpdateFailure(UpdateIssue.NETWORK)
                            progress(received)
                        }
                        null
                    }
                    429 -> throw UpdateFailure(UpdateIssue.RATE_LIMITED)
                    else -> throw UpdateFailure(UpdateIssue.NETWORK)
                }
            } ?: return
            if (!assetAllowed(next, name) && !cdnAllowed(next)) throw UpdateFailure(UpdateIssue.BAD_RELEASE)
            current = next
        }
        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }

    // A paused download may be resumed immediately. Wait for a running response reader
    // to close its stream before another call inspects, deletes or appends to the file.
    private suspend fun <T> execute(request: Request, read: (Response) -> T): T {
        val reading = AtomicBoolean(false)
        val closed = CompletableDeferred<Unit>()
        try {
            return suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resumeWith(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        reading.set(true)
                        val result = try {
                            runCatching {
                                response.use {
                                    if (!continuation.isActive) throw CancellationException()
                                    read(it)
                                }
                            }
                        } finally {
                            closed.complete(Unit)
                        }
                        continuation.resumeWith(result)
                    }
                })
            }
        } finally {
            if (reading.get() && !closed.isCompleted) withContext(NonCancellable) { closed.await() }
        }
    }
}

private const val MAX_RELEASE_BYTES = 512L * 1024
private val releaseJson = Json { ignoreUnknownKeys = true }
internal val sha256Hex = Regex("[a-fA-F0-9]{64}")

@Serializable
private data class ReleaseWire(
    @SerialName("tag_name") val tag: String = "",
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    val assets: List<AssetWire> = emptyList(),
)

@Serializable
private data class AssetWire(
    val name: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val download: String,
)

private class MissingDigest(val assetUrl: HttpUrl, val listUrl: HttpUrl) : IOException()

internal fun abiAssets(version: StableVersion, abis: List<String>) =
    abis.map { "Semplice-$version-$it.apk" } + listOf("Semplice-$version.apk", "Semplice-$version-universal.apk")

internal fun webAssets(html: String, base: HttpUrl, tag: String): Map<String, Pair<HttpUrl, String?>> {
    val links = Regex("""href=["']([^"']+)["']""")
    val digest = Regex("""sha256:([0-9a-fA-F]{64})""")
    return buildMap {
        for (block in html.split("</li>")) {
            val url = links.findAll(block).mapNotNull { base.resolve(it.groupValues[1]) }.firstOrNull { href ->
                officialReleaseAsset(href, href.pathSegments.last()) && href.pathSegments[4] == tag
            } ?: continue
            val name = url.pathSegments.last()
            require(!containsKey(name))
            put(name, url to digest.find(block)?.groupValues?.get(1))
        }
    }
}

internal const val RELEASES_PAGE = "https://github.com/hair-0/Semplice/releases"

/** Bound text layout work in both the launch dialog and the detail page. */
internal fun releaseExcerpt(body: String?): String {
    val text = body.orEmpty().trim().replace("\r\n", "\n").replace('\r', '\n')
    val limit = 4_096
    if (text.length <= limit) return text
    val end = if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
    return text.substring(0, end).trimEnd() + "…"
}

internal fun readRelease(
    json: String,
    installed: InstalledVersion,
    assetAllowed: (HttpUrl, String) -> Boolean = ::officialReleaseAsset,
    abis: List<String> = emptyList(),
    checksums: Map<String, String>? = null,
): ReleaseCheck {
    val release = try {
        releaseJson.decodeFromString<ReleaseWire>(json)
    } catch (error: SerializationException) {
        throw UpdateFailure(UpdateIssue.BAD_RELEASE, error)
    }
    if (release.draft || release.prerelease) return ReleaseCheck.NoRelease
    val assets = release.assets.filter { it.state == "uploaded" }
    val tagged = StableVersion.parse(release.tag.removePrefix("v"))
    if (tagged == null && release.tag != "apk") return ReleaseCheck.NoRelease
    val legacy = assets.mapNotNull { StableVersion.fromAsset(it.name) }.distinct()
    val version = tagged ?: when (legacy.size) {
        0 -> return ReleaseCheck.NoRelease
        1 -> legacy.single()
        else -> throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }
    if (!installed.precedes(version)) return ReleaseCheck.Current
    val names = abiAssets(version, abis)
    val name = names.firstOrNull { n -> assets.any { it.name == n } } ?: throw UpdateFailure(UpdateIssue.INCOMPATIBLE)
    val asset = assets.singleOrNull { it.name == name } ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    val url = asset.download.toHttpUrlOrNull()?.takeIf { assetAllowed(it, name) }
    val digest = if (asset.digest != null) asset.digest.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
        else checksums?.get(name)
    if (digest == null && asset.digest == null && checksums == null && url != null) {
        val list = assets.singleOrNull { it.name == "SHA256SUMS" }?.download?.toHttpUrlOrNull()
        if (list != null) throw MissingDigest(url, list)
    }
    if (url == null || digest == null || !sha256Hex.matches(digest) || asset.size <= 0) {
        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }
    return ReleaseCheck.Available(UpdateOffer(version, url, asset.size, digest.lowercase(), releaseExcerpt(release.body)))
}

private fun secureUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()

internal fun officialReleaseAsset(url: HttpUrl, name: String): Boolean {
    val segments = url.pathSegments
    return secureUrl(url) && url.host == "github.com" && segments.size == 6 &&
        segments[0].equals("hair-0", ignoreCase = true) && segments[1].equals("Semplice", ignoreCase = true) &&
        segments[2] == "releases" && segments[3] == "download" && segments[4].isNotEmpty() && segments[5] == name
}

internal fun officialReleaseCdn(url: HttpUrl): Boolean =
    secureUrl(url) && (url.host == "release-assets.githubusercontent.com" || url.host == "objects.githubusercontent.com")
