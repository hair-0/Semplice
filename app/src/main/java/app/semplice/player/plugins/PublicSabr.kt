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
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/** The bundled protocol reader has no WebView network or filesystem access. */
internal class PublicSabr(private val context: Context, private val diagnostics: app.semplice.player.data.LocalLog, client: OkHttpClient = OkHttpClient()) {
    private val lock = Mutex()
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
        dir.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach(File::delete)
    } }
    suspend fun audio(id: String, player: JsonObject, version: String): PluginAudio = withContext(Dispatchers.IO) {
        val data = player["streamingData"]?.jsonObject ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val url = data["serverAbrStreamingUrl"]?.jsonPrimitive?.content?.toHttpUrlOrNull()?.takeIf(::youtubeMedia)
            ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
        val config = player["playerConfig"]?.jsonObject?.get("mediaCommonConfig")?.jsonObject
            ?.get("mediaUstreamerRequestConfig")?.jsonObject?.get("videoPlaybackUstreamerConfig")?.jsonPrimitive?.content
            ?: throw PluginFailure(PluginIssue.PROTOCOL)
        val formats = data.preferredAudioFormats().filter { (it["itag"] as? JsonPrimitive)?.intOrNull != null }
        val format = formats.firstOrNull() ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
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
        val path = lock.withLock {
            check(dir.isDirectory || dir.mkdirs())
            val output = File(dir, "$id-$itag.$ext")
            if (output.isFile && !completeAudio(output, duration)) output.delete()
            if (!output.isFile) {
                val now = System.currentTimeMillis()
                dir.listFiles().orEmpty().filter { it.name.endsWith(".part") || now - it.lastModified() > 24 * 3600_000L }.forEach(File::delete)
                var used = dir.listFiles().orEmpty().sumOf(File::length)
                for (old in dir.listFiles().orEmpty().sortedBy(File::lastModified)) {
                    if (used <= 64L * 1024 * 1024) break
                    if (now - old.lastModified() < 60_000) continue
                    val bytes = old.length()
                    if (old.delete()) used -= bytes
                }
                val temp = File.createTempFile("audio-", ".part", dir)
                try {
                    receive(params.toString(), temp, youtubePage(id).toString())
                    if (!completeAudio(temp, duration)) throw PluginFailure(PluginIssue.PROTOCOL)
                    check(temp.renameTo(output))
                } finally { temp.delete() }
            }
            output.setLastModified(System.currentTimeMillis())
            output
        }
        PluginAudio(emptyList(), youtubePage(id).toString(), path)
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
    private suspend fun receive(config: String, file: File, referer: String) {
        val html = "<html><meta charset=utf-8><script>" + script + "</script></html>"
        val result = CompletableDeferred<Unit>()
        val pipe = Pipe(transport, file, referer, result)
        var view: WebView? = null
        try {
            withContext(Dispatchers.Main) {
                view = WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    addJavascriptInterface(pipe, "MediaPipe")
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(web: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            result.completeExceptionally(PluginFailure(PluginIssue.UNAVAILABLE))
                            return true
                        }
                        override fun onPageFinished(web: WebView, url: String?) {
                            val launch = "typeof window.downloadAudio === 'function' && (window.downloadAudio(" +
                                org.json.JSONObject.quote(config) + "), true)"
                            web.evaluateJavascript(launch) { loaded -> if (loaded != "true") pipe.stop("stream_setup") }
                        }
                    }
                    loadDataWithBaseURL("https://semplice.invalid/", html, "text/html", "UTF-8", null)
                }
            }
            if (withTimeoutOrNull(8 * 60_000L) { result.await(); true } != true) throw PluginFailure(PluginIssue.NETWORK)
        } catch (failure: PluginFailure) {
            diagnostics.event("youtube_audio", pipe.lastStage)
            throw failure
        } finally {
            pipe.close()
            withContext(NonCancellable + Dispatchers.Main) { view?.apply { removeJavascriptInterface("MediaPipe"); stopLoading(); destroy() } }
        }
    }

    private class Pipe(private val http: OkHttpClient, file: File, private val referer: String,
        private val result: CompletableDeferred<Unit>) {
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
                lastStage = "connecting"
                response?.close()
                val req = Request.Builder().url(url).header("Referer", referer).header("Origin", "https://www.youtube.com")
                    .header("Accept-Encoding", "identity").header("Accept", "application/vnd.yt-ump")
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
                if (closed) pending.cancel()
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
        } catch (_: Exception) { failed(); "!" }
        @JavascriptInterface @Synchronized fun append(raw: String): Boolean {
            if (closed || raw.length > 65536 || result.isCompleted) return false
            return try {
                val bytes = Base64.decode(raw, Base64.DEFAULT)
                written += bytes.size
                check(written <= 256L * 1024 * 1024)
                output.write(bytes)
                true
            } catch (_: Exception) { failed(); false }
        }
        @JavascriptInterface @Synchronized fun complete() {
            try { check(written > 0 && !closed); output.fd.sync(); result.complete(Unit) }
            catch (_: Exception) { failed() }
        }
        private fun failed() { result.completeExceptionally(PluginFailure(PluginIssue.UNAVAILABLE)) }
        @JavascriptInterface fun stop(code: String) {
            if (result.isCompleted) return
            val issue = when (code) {
                "restricted" -> PluginIssue.RESTRICTED
                "stalled" -> PluginIssue.NETWORK
                else -> PluginIssue.PROTOCOL
            }
            if (code in setOf("restricted", "stalled", "format", "protocol", "incomplete", "ump", "stream_setup")) lastStage = code
            result.completeExceptionally(PluginFailure(issue))
        }
        @Synchronized fun close() { closed = true; call?.cancel(); response?.close(); output.close() }
    }
}
