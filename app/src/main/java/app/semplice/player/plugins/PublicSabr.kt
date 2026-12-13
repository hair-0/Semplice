package app.semplice.player.plugins

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadFailure
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

internal class AudioTransferProgress(val update: suspend (Long, Long) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AudioTransferProgress>
}

// A renderer failure affects every audio format. Trying a different bitrate would
// just restart the failing process and keep the same download waiting.
internal class RendererUnavailable(val stage: String) : Exception(stage)
internal fun canTryAnotherFormat(failure: PluginFailure) =
    failure.cause !is RendererUnavailable && failure.issue in setOf(PluginIssue.PROTOCOL, PluginIssue.UNAVAILABLE)

/** The bundled protocol reader has no WebView network or filesystem access. */
internal class PublicSabr(private val context: Context, private val diagnostics: app.semplice.player.data.LocalLog, client: OkHttpClient = OkHttpClient()) {
    private val lock = Mutex()
    private val inFlight = mutableMapOf<String, CompletableDeferred<PluginAudio>>()
    private val renderers = Semaphore(2)
    private val dir = File(context.cacheDir, "youtube-audio")
    private val transport = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(45, TimeUnit.SECONDS).build()
    private val script by lazy { context.assets.open("youtube/sabr.js").bufferedReader().use { it.readText() } }

    // Only atomically published cache files match. Interrupted transfers always have a .part suffix.
    suspend fun cachedAudio(id: String): PluginAudio? = withContext(Dispatchers.IO) {
        require(youtubeTrackId(id, id) != null)
        val candidates = dir.listFiles { _, name ->
            val format = name.removePrefix("$id-")
            name.startsWith("$id-") && format.substringBefore('.').toIntOrNull() != null &&
                format.substringAfter('.') in setOf("m4a", "webm")
        }.orEmpty()
        val file = candidates.sortedByDescending(File::lastModified).firstOrNull {
            it.isFile && completeAudio(it) && it.setLastModified(System.currentTimeMillis())
        } ?: return@withContext null
        PluginAudio(emptyList(), youtubePage(id).toString(), file)
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) { lock.withLock {
        // Playing files have open descriptors. Keep recent handoffs until both consumers can open them.
        val cutoff = System.currentTimeMillis() - 60_000
        dir.listFiles().orEmpty().filter { !it.name.endsWith(".part") && it.lastModified() < cutoff }.forEach(File::delete)
    } }
    suspend fun audio(id: String, player: JsonObject, version: String): PluginAudio = withContext(Dispatchers.IO) {
        require(youtubeTrackId(id, id) != null)
        val mine = CompletableDeferred<PluginAudio>()
        val shared = lock.withLock { inFlight.getOrPut(id) { mine } }
        if (shared !== mine) return@withContext shared.await()
        try {
            val audio = renderers.withPermit { resolve(id, player, version) }
            mine.complete(audio)
            audio
        } catch (error: Throwable) {
            mine.completeExceptionally(if (error is CancellationException) PluginFailure(PluginIssue.NETWORK) else error)
            throw error
        } finally {
            withContext(NonCancellable) { lock.withLock { inFlight.remove(id) } }
        }
    }

    private suspend fun resolve(id: String, player: JsonObject, version: String): PluginAudio {
        val data = player["streamingData"]?.jsonObject ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val (url, config) = player.publicStreamConfig() ?: throw PluginFailure(PluginIssue.PROTOCOL)
        val formats = data.preferredAudioFormats().filter { (it["itag"] as? JsonPrimitive)?.intOrNull != null }
        if (formats.isEmpty()) throw PluginFailure(PluginIssue.UNAVAILABLE)
        var last: PluginFailure? = null
        for (candidate in formats.distinctBy { it["itag"] }.take(3)) {
            try {
                return fetchFormat(id, player, version, url, config, formats, candidate)
            } catch (error: PluginFailure) {
                if (!canTryAnotherFormat(error)) throw error
                last = error
            }
        }
        throw last ?: PluginFailure(PluginIssue.UNAVAILABLE)
    }

    private suspend fun fetchFormat(id: String, player: JsonObject, version: String, url: HttpUrl, config: String,
        formats: List<JsonObject>, format: JsonObject): PluginAudio {
        val duration = format["approxDurationMs"]?.jsonPrimitive?.longOrNull
            ?: player["videoDetails"]?.jsonObject?.get("lengthSeconds")?.jsonPrimitive?.longOrNull?.times(1000)
            ?: throw PluginFailure(PluginIssue.PROTOCOL)
        if (duration <= 0) throw PluginFailure(PluginIssue.PROTOCOL)
        val itag = format.getValue("itag").jsonPrimitive.int
        val ext = if (format.getValue("mimeType").jsonPrimitive.content.startsWith("audio/mp4")) "m4a" else "webm"
        val params = buildJsonObject {
            put("videoId", id); put("serverAbrStreamingUrl", url.toString()); put("videoPlaybackUstreamerConfig", config)
            put("formats", JsonArray(formats)); put("itag", itag)
            putJsonObject("clientInfo") { put("clientName", 1); put("clientVersion", version) }
        }
        val path = run {
            check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
            val output = File(dir, "$id-$itag.$ext")
            if (output.isFile && !completeAudio(output, duration)) output.delete()
            if (!output.isFile) {
                val now = System.currentTimeMillis()
                dir.listFiles().orEmpty().filter { now - it.lastModified() > 24 * 3600_000L }.forEach(File::delete)
                var used = dir.listFiles().orEmpty().sumOf(File::length)
                for (old in dir.listFiles().orEmpty().sortedBy(File::lastModified)) {
                    if (used <= 64L * 1024 * 1024) break
                    if (old.name.endsWith(".part") || now - old.lastModified() < 60_000) continue
                    val bytes = old.length()
                    if (old.delete()) used -= bytes
                }
                val temp = File.createTempFile("audio-", ".part", dir)
                try {
                    val expected = format["contentLength"]?.jsonPrimitive?.longOrNull ?: -1L
                    if (expected > 256L * 1024 * 1024) throw DownloadFailure(DownloadError.FILE_LIMIT)
                    val referer = youtubePage(id).toString()
                    try {
                        val state = NativeAudioSegments(id, version, config, format)
                        if (withTimeoutOrNull(8 * 60_000L) {
                                receiveNative(state, url, temp, referer, expected)
                                true
                            } != true) throw PluginFailure(PluginIssue.NETWORK)
                    } catch (_: ComplexAudioStream) {
                        // Start clean on a supported but complex stream. Access denials,
                        // incomplete segments and network failures never enter this path.
                        diagnostics.event("youtube_audio", "complex_stream")
                        receive(params.toString(), temp, referer, expected)
                    } catch (failure: PluginFailure) {
                        diagnostics.event("youtube_audio", "native_" + failure.issue.name)
                        throw failure
                    }
                    if (!completeAudio(temp, duration)) throw PluginFailure(PluginIssue.PROTOCOL)
                    check(temp.renameTo(output))
                } finally { temp.delete() }
            }
            output.setLastModified(System.currentTimeMillis())
            output
        }
        return PluginAudio(emptyList(), youtubePage(id).toString(), path)
    }

    private suspend fun receiveNative(state: NativeAudioSegments, initial: HttpUrl, file: File,
        referer: String, expected: Long) {
        var url = initial
        var sequence = 0
        var stalled = 0
        val started = System.nanoTime()
        val progress = currentCoroutineContext()[AudioTransferProgress]
        FileOutputStream(file).use { output ->
            while (!state.finished) {
                currentCoroutineContext().ensureActive()
                if (sequence >= 2048 || stalled >= 3) throw PluginFailure(PluginIssue.PROTOCOL)
                if (expiredYoutubeMedia(url)) throw PluginFailure(PluginIssue.UNAVAILABLE)
                val payload = state.request((System.nanoTime() - started) / 1_000_000)
                val bytes = state.written
                var next = url.newBuilder().setQueryParameter("rn", sequence++.toString()).build()
                val redirects = mutableSetOf<HttpUrl>()
                while (true) {
                    if (!redirects.add(next) || redirects.size > 4) throw PluginFailure(PluginIssue.PROTOCOL)
                    val request = Request.Builder().url(next).header("Referer", referer)
                        .header("Origin", "https://www.youtube.com").header("User-Agent", YOUTUBE_USER_AGENT)
                        .header("Accept-Encoding", "identity").header("Accept", "application/vnd.yt-ump")
                        .post(payload.toRequestBody("application/x-protobuf".toMediaType())).build()
                    // Use the same cancellable OkHttp path as search, including cancellation
                    // while the network stack is reading a part. No Chromium renderer is needed.
                    val moved = transport.consume(request) { response ->
                        if (response.code == 307 || response.code == 308) {
                            response.header("Location")?.let(next::resolve)?.takeIf(::youtubeMedia)
                                ?: throw PluginFailure(PluginIssue.PROTOCOL)
                        } else {
                            val issue = when (response.code) {
                                401, 403, 412 -> PluginIssue.RESTRICTED
                                429 -> PluginIssue.LIMIT
                                in 500..599 -> PluginIssue.NETWORK
                                in 200..299 -> null
                                else -> PluginIssue.UNAVAILABLE
                            }
                            if (issue != null) throw PluginFailure(issue,
                                retryAfterMs = retryAfterMillis(response.header("Retry-After")))
                            if (response.body.contentType()?.let { it.type + "/" + it.subtype } != "application/vnd.yt-ump")
                                throw PluginFailure(PluginIssue.PROTOCOL)
                            state.accept(response.body.byteStream().buffered(), output)
                            null
                        }
                    }
                    if (moved == null) break
                    next = moved
                }
                stalled = if (bytes == state.written) stalled + 1 else 0
                progress?.update(state.written, expected)
                state.redirect?.let { url = it }
                if (!state.finished) delay(maxOf(state.delayMs, if (stalled > 0) 500L else 0L))
            }
            if (state.written == 0L || (expected > 0 && state.written != expected))
                throw PluginFailure(PluginIssue.PROTOCOL)
            progress?.update(state.written, state.written)
        }
    }

    private fun completeAudio(file: File, durationMs: Long? = null): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.path)
            if (extractor.trackCount != 1) return false
            val format = extractor.getTrackFormat(0)
            if (!format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) return false
            val duration = durationMs ?: if (format.containsKey(MediaFormat.KEY_DURATION))
                format.getLong(MediaFormat.KEY_DURATION) / 1000 else return false
            if (duration <= 0 || duration > Long.MAX_VALUE / 1000) return false
            extractor.selectTrack(0)
            extractor.seekTo((duration - 1000).coerceAtLeast(0) * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var last = extractor.sampleTime
            while (extractor.advance()) last = extractor.sampleTime
            last >= (duration - 2000).coerceAtLeast(0) * 1000
        } catch (_: Exception) { false } finally { extractor.release() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun receive(config: String, file: File, referer: String, expected: Long) {
        val html = "<html><meta charset=utf-8><script>" + script + "</script></html>"
        val result = CompletableDeferred<Unit>()
        val pipe = Pipe(transport, file, referer, result)
        var view: WebView? = null
        try {
            withContext(Dispatchers.Main) {
                val reader = try {
                    WebView(context)
                } catch (_: RuntimeException) {
                    throw PluginFailure(PluginIssue.UNAVAILABLE, RendererUnavailable("renderer_missing"))
                }
                view = reader
                reader.apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    addJavascriptInterface(pipe, "MediaPipe")
                    webViewClient = object : WebViewClient() {
                        private var started = false
                        override fun onRenderProcessGone(web: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            result.completeExceptionally(PluginFailure(PluginIssue.UNAVAILABLE, RendererUnavailable("renderer_gone")))
                            return true
                        }
                        override fun onPageFinished(web: WebView, url: String?) {
                            // Some WebView versions can report page completion more than once.
                            if (started || result.isCompleted) return
                            started = true
                            val launch = "typeof window.downloadAudio === 'function' && (window.downloadAudio(" +
                                org.json.JSONObject.quote(config) + "), true)"
                            web.evaluateJavascript(launch) { loaded -> if (loaded != "true") pipe.stop("stream_setup") }
                        }
                    }
                    loadDataWithBaseURL("https://semplice.invalid/", html, "text/html", "UTF-8", null)
                }
            }
            val progress = currentCoroutineContext()[AudioTransferProgress]
            if (withTimeoutOrNull(8 * 60_000L) {
                    // Limit a stalled WebView separately from a long, actively transferring file.
                    result.invokeOnCompletion { pipe.started.complete(Unit) }
                    if (withTimeoutOrNull(90_000L) { pipe.started.await() } == null)
                        throw PluginFailure(PluginIssue.UNAVAILABLE, RendererUnavailable("renderer_timeout"))
                    var last = -1L
                    while (!result.isCompleted && progress != null) {
                        val bytes = file.length()
                        if (bytes != last) progress.update(bytes, expected)
                        last = bytes
                        withTimeoutOrNull(400L) { result.await() }
                    }
                    result.await()
                    progress?.update(file.length(), file.length())
                    true
                } != true) throw PluginFailure(PluginIssue.NETWORK)
        } catch (failure: PluginFailure) {
            diagnostics.event("youtube_audio", (failure.cause as? RendererUnavailable)?.stage ?: pipe.lastStage)
            throw failure
        } finally {
            pipe.close()
            withContext(NonCancellable + Dispatchers.Main) { view?.apply { removeJavascriptInterface("MediaPipe"); stopLoading(); destroy() } }
        }
    }

    private class Pipe(private val http: OkHttpClient, file: File, private val referer: String,
        private val result: CompletableDeferred<Unit>) {
        val started = CompletableDeferred<Unit>()
        @Volatile private var closed = false
        @Volatile private var call: Call? = null
        private var response: Response? = null
        private val output = FileOutputStream(file)
        private var written = 0L
        private val buffer = ByteArray(48 * 1024)
        @Volatile var lastStage = "renderer_start"
            private set
        @JavascriptInterface fun request(raw: String, payload: String): Int {
            if (closed || result.isCompleted || payload.length > 2_000_000) return 400
            val url = raw.toHttpUrlOrNull()?.takeIf(::youtubeMedia) ?: return 403
            return try {
                started.complete(Unit)
                lastStage = "connecting"
                response?.close()
                val req = Request.Builder().url(url).header("Referer", referer).header("Origin", "https://www.youtube.com")
                    .header("User-Agent", YOUTUBE_USER_AGENT).header("Accept-Encoding", "identity").header("Accept", "application/vnd.yt-ump")
                    .post(Base64.decode(payload, Base64.DEFAULT).toRequestBody("application/x-protobuf".toMediaType())).build()
                val reply = send(req)
                response = reply
                lastStage = "http_" + reply.code
                if (reply.isSuccessful && reply.body.contentType()?.let { it.type + "/" + it.subtype } != "application/vnd.yt-ump") {
                    lastStage = "response_type"
                    result.completeExceptionally(PluginFailure(PluginIssue.PROTOCOL))
                }
                if (!reply.isSuccessful) {
                    val issue = when (reply.code) {
                        401, 403, 412 -> PluginIssue.RESTRICTED
                        429 -> PluginIssue.LIMIT
                        in 500..599 -> PluginIssue.NETWORK
                        else -> PluginIssue.UNAVAILABLE
                    }
                    result.completeExceptionally(PluginFailure(issue, retryAfterMs = retryAfterMillis(reply.header("Retry-After"))))
                }
                reply.code
            } catch (failure: PluginFailure) {
                result.completeExceptionally(failure)
                400
            } catch (_: java.io.IOException) {
                lastStage = "connection_failed"
                result.completeExceptionally(PluginFailure(PluginIssue.NETWORK))
                503
            }
        }
        private fun send(initial: Request): Response {
            var request = initial
            val visited = mutableSetOf(initial.url)
            while (true) {
                val pending = http.newCall(request)
                call = pending
                if (closed || result.isCompleted) pending.cancel()
                val reply = pending.execute()
                if (reply.code != 307 && reply.code != 308) return reply
                val next = reply.use {
                    it.header("Location")?.let(request.url::resolve)?.takeIf(::youtubeMedia)
                }
                if (next == null || visited.size >= 4 || !visited.add(next)) {
                    lastStage = "cdn_redirect"
                    throw PluginFailure(PluginIssue.PROTOCOL)
                }
                request = request.newBuilder().url(next).build()
            }
        }
        @JavascriptInterface fun readBlock(): String = try {
            val n = if (closed) -1 else response?.body?.byteStream()?.read(buffer) ?: -1
            if (n < 0) { response?.close(); "" } else Base64.encodeToString(buffer, 0, n, Base64.NO_WRAP)
        } catch (_: Exception) {
            lastStage = "read_failed"
            result.completeExceptionally(PluginFailure(PluginIssue.NETWORK))
            "!"
        }
        @JavascriptInterface @Synchronized fun append(raw: String): Boolean {
            if (closed || raw.length > 65536 || result.isCompleted) return false
            return try {
                val bytes = Base64.decode(raw, Base64.DEFAULT)
                written += bytes.size
                if (written > 256L * 1024 * 1024) {
                    result.completeExceptionally(DownloadFailure(DownloadError.FILE_LIMIT))
                    return false
                }
                output.write(bytes)
                true
            } catch (_: Exception) { failed(); false }
        }
        @JavascriptInterface @Synchronized fun complete() {
            try { check(written > 0 && !closed); output.fd.sync(); result.complete(Unit) }
            catch (_: Exception) { failed() }
        }
        private fun failed() { result.completeExceptionally(DownloadFailure(DownloadError.STORAGE)) }
        @JavascriptInterface fun stop(code: String) {
            if (result.isCompleted) return
            if (code == "stream_setup") {
                result.completeExceptionally(PluginFailure(PluginIssue.PROTOCOL, RendererUnavailable(code)))
                return
            }
            val issue = when (code) {
                "restricted" -> PluginIssue.RESTRICTED
                "stalled" -> PluginIssue.NETWORK
                else -> PluginIssue.PROTOCOL
            }
            if (code in setOf("restricted", "stalled", "format", "protocol", "incomplete", "ump")) lastStage = code
            result.completeExceptionally(PluginFailure(issue))
        }
        @Synchronized fun close() { closed = true; call?.cancel(); response?.close(); output.close() }
    }
}
