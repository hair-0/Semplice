package app.semplice.player.downloads

import android.os.SystemClock
import app.semplice.player.plugins.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException

internal data class AudioRange(val start: Long, val end: Long, val total: Long)
private val rangePattern = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
internal fun audioRange(value: String?, length: Long): AudioRange? {
    val fields = rangePattern.matchEntire(value?.trim().orEmpty())?.groupValues ?: return null
    val first = fields[1].toLongOrNull() ?: return null
    val end = fields[2].toLongOrNull() ?: return null
    val total = fields[3].toLongOrNull() ?: return null
    return AudioRange(first, end, total).takeIf {
        first <= end && end < total && (length < 0 || length == end - first + 1)
    }
}

internal fun strongAudioTag(raw: String?) = raw?.trim()?.takeIf {
    it.length in 2..256 && it.first() == '"' && it.last() == '"' &&
        it.drop(1).dropLast(1).all { c -> c.code in 33..126 && c != '"' }
}

/** A generic CDN content type must not silently turn WebM into a mislabeled M4A file. */
internal fun containerMime(file: File): String {
    val header = ByteArray(8)
    if (file.inputStream().use { it.read(header) } == header.size) {
        if (header[0] == 0x1a.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xdf.toByte() && header[3] == 0xa3.toByte()) return "audio/webm"
        if (header.decodeToString(4, 8) == "ftyp") return "audio/mp4"
    }
    throw DownloadFailure(DownloadError.INVALID_AUDIO)
}

/** The task token binds the file to one recording. Never persist a signed URL or request headers. */
internal class ResumableAudio(directory: File, token: String,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    companion object {
        fun clean(directory: File, active: Set<String>) {
            val retained = active.map { java.util.UUID.nameUUIDFromBytes(it.encodeToByteArray()).toString() }.toSet()
            directory.listFiles().orEmpty().filter { it.extension in setOf("part", "validator") && it.nameWithoutExtension !in retained }
                .forEach(File::delete)
        }
    }
    private val key = java.util.UUID.nameUUIDFromBytes(token.encodeToByteArray())
    private val part = File(directory, "$key.part")
    private val info = File(directory, "$key.validator")
    fun discard() { part.delete(); info.delete() }

    private inline fun <T> storage(action: () -> T): T =
        try { action() } catch (_: IOException) { throw DownloadFailure(DownloadError.STORAGE) }

    suspend fun fetch(client: OkHttpClient, request: Request, report: suspend (Long, Long) -> Unit): Response {
        val format = if (allowedBiliMedia(request.url)) {
            // Retain a stable resource identity, never a signed query or an expiring CDN hostname.
            java.util.UUID.nameUUIDFromBytes(request.url.encodedPath.encodeToByteArray()).toString()
        } else request.url.queryParameter("itag")?.toIntOrNull()?.toString()
        val previous = if (info.length() in 1..512) runCatching { info.readLines() }.getOrNull() else null
        var tag = previous?.getOrNull(1)?.let(::strongAudioTag)
        var total = previous?.getOrNull(2)?.toLongOrNull() ?: -1
        var mime = previous?.getOrNull(3).orEmpty()
        if (format == null || previous?.firstOrNull() != format || tag == null || total !in 1..MAX_AUDIO_BYTES ||
            part.length() !in 1 until total || mime.isBlank()) { discard(); tag = null; total = -1 }
        val scratch = ByteArray(65536)
        var last = 0L
        var restarted = false
        repeat(256) {
            currentCoroutineContext().ensureActive()
            val offset = part.length()
            val req = request.newBuilder().header("Accept-Encoding", "identity").apply {
                if (offset > 0) {
                    header("Range", "bytes=$offset-")
                    header("If-Range", requireNotNull(tag))
                }
            }.build()
            var finished = false
            client.newCall(req).withResponse { response ->
                val length = response.body.contentLength()
                val incoming = strongAudioTag(response.header("ETag"))
                val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                when (response.code) {
                    401,403,410,404,412,429,451 -> throw AudioHttpError(response.code, retryAfterMillis(response.header("Retry-After")))
                    416 -> {
                        if (offset == 0L || restarted) throw DownloadFailure(DownloadError.SOURCE_PROTOCOL)
                        discard(); restarted = true
                        return@withResponse
                    }
                    200,206 -> Unit
                    else -> throw DownloadFailure(DownloadError.SERVER)
                }
                val range = if (response.code == 206) audioRange(response.header("Content-Range"), length)
                    ?: throw DownloadFailure(DownloadError.SOURCE_PROTOCOL) else null
                val start = range?.start ?: 0L
                if (range != null && (start != offset || offset > 0 &&
                        (incoming != tag || range.total != total || type != mime))) {
                    discard()
                    if (restarted || offset == 0L) throw DownloadFailure(DownloadError.SOURCE_PROTOCOL)
                    restarted = true
                    return@withResponse
                }
                if (type !in setOf("", "audio/webm", "audio/mp4", "audio/m4a", "audio/x-m4a", "video/mp4", "application/octet-stream"))
                    throw DownloadFailure(DownloadError.INVALID_AUDIO)
                if (start == 0L) {
                    discard()
                    mime = type
                    total = range?.total ?: length
                    tag = incoming
                    if (total > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                    storage {
                        if (part.parentFile?.let { !it.isDirectory && !it.mkdirs() && !it.isDirectory } == true) throw IOException()
                        if (format != null && tag != null && total > 0) info.writeText("$format\n$tag\n$total\n$mime")
                    }
                }
                if (range != null && range.end + 1 < total && tag == null) throw DownloadFailure(DownloadError.SOURCE_PROTOCOL)
                var received = start
                val stream = response.body.byteStream()
                storage { java.io.FileOutputStream(part, start > 0) }.use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = stream.read(scratch)
                        if (n == -1) break
                        received += n
                        if (received > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                        if (range != null && received > range.end + 1) throw DownloadFailure(DownloadError.SOURCE_PROTOCOL)
                        storage { output.write(scratch, 0, n) }
                        val now = clock()
                        if (now - last >= 250) { report(received, total); last = now }
                    }
                }
                if (received == start || range != null && received != range.end + 1 ||
                    range == null && total >= 0 && received != total) throw DownloadFailure(DownloadError.TRANSFER)
                finished = total < 0 || received == total
            }
            if (finished) {
                if (mime.isEmpty() || mime == "application/octet-stream") mime = containerMime(part)
                report(part.length(), part.length())
                return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Type", mime).body(part.source().buffer().asResponseBody(mime.toMediaTypeOrNull(), part.length())).build()
            }
        }
        throw DownloadFailure(DownloadError.SOURCE_PROTOCOL)
    }
}

internal class AudioHttpError(val status: Int, val waitMillis: Long?) : IOException()
