package app.semplice.player.downloads

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.text.Html
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.consume
import app.semplice.player.plugins.youtubeTrackId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

internal data class CommonsRecording(val pageId: Long, val title: String, val artist: String, val license: String,
    val licenseUrl: String, val file: HttpUrl, val seconds: Double) {
    val page get() = "https://commons.wikimedia.org/w/index.php?curid=$pageId"
    val attribution get() = "$title — $artist. $license ($licenseUrl). $page. Audio extracted from the original recording."
}

/** A separately chosen Commons file, whose source field links back to this exact recording. */
internal class CommonsAudio(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(25, TimeUnit.SECONDS).build()
    private val media = http.newBuilder().callTimeout(8, TimeUnit.MINUTES).build()
    private fun request(url: HttpUrl) = Request.Builder().url(url)
        .header("User-Agent", "Semplice/0.1.6 (https://github.com/hair-0/semplice)").build()

    suspend fun find(video: String, selected: Long? = null): List<CommonsRecording> {
        require(youtubeTrackId(video, video) != null)
        val api = "https://commons.wikimedia.org/w/api.php".toHttpUrl()
        for (link in listOf("www.youtube.com/watch?v=$video", "youtu.be/$video", "youtube.com/watch?v=$video")) {
            val url = api.newBuilder().apply {
                addQueryParameter("action", "query"); addQueryParameter("format", "json"); addQueryParameter("formatversion", "2")
                if (selected != null) addQueryParameter("pageids", selected.toString()) else {
                    addQueryParameter("generator", "exturlusage"); addQueryParameter("geuquery", link)
                    addQueryParameter("geunamespace", "6"); addQueryParameter("geulimit", "12")
                }
                addQueryParameter("prop", "videoinfo"); addQueryParameter("viprop", "extmetadata|derivatives|size|url")
                addQueryParameter("viextmetadatafilter", "LicenseShortName|LicenseUrl|Artist|Credit")
            }.build()
            val results = http.consume(request(url)) { response ->
                when (response.code) {
                    429 -> throw PluginFailure(PluginIssue.LIMIT)
                    !in 200..299 -> throw PluginFailure(PluginIssue.NETWORK)
                }
                if (response.body.source().request(1_048_577)) throw PluginFailure(PluginIssue.PROTOCOL)
                val root = try { Json.parseToJsonElement(response.body.string()) as? JsonObject }
                    catch (_: kotlinx.serialization.SerializationException) { null } ?: throw PluginFailure(PluginIssue.PROTOCOL)
                if (root.containsKey("error")) throw PluginFailure(PluginIssue.PROTOCOL)
                val pages = root["query"]?.jsonObject?.get("pages") as? JsonArray
                pages.orEmpty().mapNotNull { recording(it.jsonObject, video) }.filter { selected == null || it.pageId == selected }
            }
            if (results.isNotEmpty() || selected != null) return results
        }
        return emptyList()
    }

    suspend fun <T> withAudio(context: Context, recording: CommonsRecording, progress: suspend (Long, Long) -> Unit, use: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "commons-transfers")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw DownloadFailure(DownloadError.STORAGE)
        val stale = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        dir.listFiles().orEmpty().filter { it.isFile && it.lastModified() < stale }.forEach(File::delete)
        val source = File.createTempFile("source-", ".webm", dir)
        try {
            media.newCall(request(recording.file)).withResponse { response ->
                if (response.code != 200) throw PluginFailure(if (response.code == 429) PluginIssue.LIMIT else PluginIssue.NETWORK)
                val length = response.body.contentLength()
                if (length > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                if (length > 0 && length > dir.usableSpace - 8L * 1024 * 1024) throw DownloadFailure(DownloadError.STORAGE)
                progress(0L, length)
                var notified = SystemClock.elapsedRealtime()
                source.outputStream().buffered().use { out ->
                    val input = response.body.byteStream(); val bytes = ByteArray(64 * 1024); var written = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(bytes); if (n == -1) break
                        written += n
                        if (written > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                        out.write(bytes, 0, n)
                        val now = SystemClock.elapsedRealtime()
                        if (now - notified >= 300) { progress(written, length); notified = now }
                    }
                    if (written == 0L || length >= 0 && written != length) throw DownloadFailure(DownloadError.TRANSFER)
                }
            }
            val audio = File.createTempFile("audio-", ".opus", dir)
            try { extractOpus(source, audio, recording.seconds); use(audio) } finally { audio.delete() }
        } finally { source.delete() }
    }

    companion object {
        fun selectedPage(raw: String): Long? {
            val url = raw.toHttpUrlOrNull() ?: return null
            return url.queryParameter("curid")?.toLongOrNull()?.takeIf { it > 0 && raw == "https://commons.wikimedia.org/w/index.php?curid=$it" }
        }

        internal fun recording(page: JsonObject, video: String): CommonsRecording? {
            val pageId = page["pageid"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: return null
            if (page["ns"]?.jsonPrimitive?.intOrNull != 6) return null
            val info = (page["videoinfo"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
            val metadata = info["extmetadata"] as? JsonObject ?: return null
            fun field(key: String) = (metadata[key] as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull.orEmpty()
            val citesSource = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(field("Credit")).any {
                val url = it.groupValues[1].replace("&amp;", "&").toHttpUrlOrNull()
                when (url?.host) {
                    "www.youtube.com", "youtube.com", "m.youtube.com" -> url.encodedPath == "/watch" && url.queryParameter("v") == video
                    "youtu.be" -> url.encodedPath == "/$video"
                    else -> false
                }
            }
            if (!citesSource) return null
            val licenseUrl = field("LicenseUrl").toHttpUrlOrNull() ?: return null
            if (licenseUrl.host != "creativecommons.org" || licenseUrl.username.isNotEmpty() || licenseUrl.password.isNotEmpty() || licenseUrl.port != HttpUrl.defaultPort(licenseUrl.scheme) || !Regex("/(?:licenses/by(?:-sa)?|publicdomain/zero)/[1-4]\\.0/?").matches(licenseUrl.encodedPath)) return null
            val license = field("LicenseShortName").takeIf(String::isNotBlank) ?: return null
            val artist = Html.fromHtml(field("Artist"), Html.FROM_HTML_MODE_LEGACY).toString().trim().takeIf(String::isNotBlank) ?: return null
            val seconds = info["duration"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0 } ?: return null
            val variants = (info["derivatives"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val file = variants.filter { it["type"]?.jsonPrimitive?.content.orEmpty().let { t -> t.startsWith("video/webm") && "opus" in t } }
                .sortedBy { it["bandwidth"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE }.firstNotNullOfOrNull {
                    it["src"]?.jsonPrimitive?.content?.toHttpUrlOrNull()?.takeIf { u -> u.isHttps && u.port == 443 && u.host == "upload.wikimedia.org" && u.username.isEmpty() && u.password.isEmpty() }
                } ?: return null
            return CommonsRecording(pageId, page.getValue("title").jsonPrimitive.content.removePrefix("File:"), artist, license, licenseUrl.toString(), file, seconds)
        }
    }
}

private suspend fun extractOpus(source: File, output: File, seconds: Double) {
    val ex = MediaExtractor()
    try {
        ex.setDataSource(source.path)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS }
            ?: throw DownloadFailure(DownloadError.INVALID_AUDIO)
        muxOpus(ex, track, output, seconds)
    } finally { ex.release() }
}
