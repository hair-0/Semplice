package app.semplice.player.updates

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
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

    override suspend fun check(installed: StableVersion): ReleaseCheck = execute(
        Request.Builder().url(latest)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2026-03-10")
            .header("User-Agent", "Semplice-Android")
            .build(),
    ) { response ->
        when (response.code) {
            404 -> ReleaseCheck.NoRelease
            429 -> throw UpdateFailure(UpdateIssue.RATE_LIMITED)
            403 -> throw UpdateFailure(
                if (response.header("X-RateLimit-Remaining") == "0" || response.header("Retry-After") != null) {
                    UpdateIssue.RATE_LIMITED
                } else UpdateIssue.NETWORK,
            )
            200 -> {
                val body = response.body.source()
                if (body.request(MAX_RELEASE_BYTES + 1)) throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                readRelease(body.readUtf8(), installed, assetAllowed)
            }
            else -> throw UpdateFailure(UpdateIssue.NETWORK)
        }
    }

    override suspend fun download(offer: UpdateOffer, destination: File, progress: (Long) -> Unit) {
        val name = "Semplice-${offer.version}.apk"
        if (!assetAllowed(offer.download, name)) throw UpdateFailure(UpdateIssue.BAD_RELEASE)
        var current = offer.download
        repeat(6) {
            val request = Request.Builder().url(current)
                .header("User-Agent", "Semplice-Android")
                .header("Accept-Encoding", "identity")
                .build()
            val next = execute(request) { response ->
                when (response.code) {
                    301, 302, 303, 307, 308 -> response.header("Location")?.let(current::resolve)
                        ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                    200 -> {
                        val body = response.body
                        val advertisedLength = body.contentLength()
                        if (advertisedLength >= 0 && advertisedLength != offer.size) {
                            throw UpdateFailure(UpdateIssue.BAD_APK)
                        }
                        val output = try {
                            Files.newOutputStream(destination.toPath(), StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
                        } catch (error: IOException) {
                            throw UpdateFailure(UpdateIssue.STORAGE, error)
                        }
                        output.use { file ->
                            val input = body.byteStream()
                            val buffer = ByteArray(64 * 1024)
                            var received = 0L
                            var reported = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break
                                if (count > offer.size - received) throw UpdateFailure(UpdateIssue.BAD_APK)
                                try {
                                    file.write(buffer, 0, count)
                                } catch (error: IOException) {
                                    throw UpdateFailure(UpdateIssue.STORAGE, error)
                                }
                                received += count
                                if (received - reported >= 256 * 1024) {
                                    reported = received
                                    progress(received)
                                }
                            }
                            if (received != offer.size) throw UpdateFailure(UpdateIssue.BAD_APK)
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

    // Consume the response inside the cancellable operation, including streaming the APK body.
    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (!continuation.isActive) throw CancellationException()
                            read(it)
                        }
                    })
                }
            })
        }
}

private const val MAX_RELEASE_BYTES = 512L * 1024
private val releaseJson = Json { ignoreUnknownKeys = true }
internal val sha256Hex = Regex("[a-fA-F0-9]{64}")

@Serializable
private data class ReleaseWire(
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

internal fun readRelease(
    json: String,
    installed: StableVersion,
    assetAllowed: (HttpUrl, String) -> Boolean = ::officialReleaseAsset,
): ReleaseCheck {
    val release = try {
        releaseJson.decodeFromString<ReleaseWire>(json)
    } catch (error: SerializationException) {
        throw UpdateFailure(UpdateIssue.BAD_RELEASE, error)
    }
    if (release.draft || release.prerelease) return ReleaseCheck.NoRelease
    val candidates = release.assets.mapNotNull { asset ->
        StableVersion.fromAsset(asset.name)?.takeIf { asset.state == "uploaded" }?.let { it to asset }
    }
    if (candidates.isEmpty()) return ReleaseCheck.NoRelease
    val (version, asset) = candidates.singleOrNull() ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    if (version <= installed) return ReleaseCheck.Current
    val url = asset.download.toHttpUrlOrNull()?.takeIf { assetAllowed(it, asset.name) }
    val digest = asset.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
    if (url == null || digest == null || !sha256Hex.matches(digest) || asset.size <= 0) {
        throw UpdateFailure(UpdateIssue.BAD_RELEASE)
    }
    return ReleaseCheck.Available(UpdateOffer(version, url, asset.size, digest.lowercase(), release.body.orEmpty()))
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
