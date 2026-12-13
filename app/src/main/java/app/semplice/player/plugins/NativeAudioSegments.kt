package app.semplice.player.plugins

import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadFailure
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// VideoPlaybackAbrRequest, MediaHeader and UMP field numbers follow googlevideo 5.2.0.
// Only public, single-track VOD needs this reader. Never persist the request state or CDN URL.
private fun malformed(): Nothing = throw PluginFailure(PluginIssue.PROTOCOL)
private fun InputStream.octet() = read().also { if (it < 0) malformed() }

private fun InputStream.ump(first: Int = octet()): Int {
    if (first < 128) return first
    val count = when { first < 192 -> 1; first < 224 -> 2; first < 240 -> 3; else -> 4 }
    val shift = if (count == 4) 0 else 7 - count
    var value = first and ((1 shl shift) - 1)
    repeat(count) { value = value or (octet() shl (shift + it * 8)) }
    return value.also { if (it < 0) malformed() }
}

private fun InputStream.varint(): Long {
    var value = 0L
    for (shift in 0..63 step 7) {
        val b = octet()
        if (shift == 63 && b > 1) malformed()
        value = value or ((b and 127).toLong() shl shift)
        if (b < 128) return value
    }
    malformed()
}

private fun InputStream.takeExactly(size: Int): ByteArray {
    if (size !in 0..1_048_576) malformed()
    val bytes = ByteArray(size)
    var from = 0
    while (from < size) {
        val n = read(bytes, from, size - from)
        if (n <= 0) malformed()
        from += n
    }
    return bytes
}

private class Fields(data: ByteArray) {
    private val values = hashMapOf<Int, Any>()
    init {
        val stream = ByteArrayInputStream(data)
        var count = 0
        while (stream.available() > 0) {
            val key = stream.varint()
            if (key !in 8..0xffffffffL || ++count > 512) malformed()
            val k = (key ushr 3).toInt()
            values[k] = when ((key and 7).toInt()) {
                0 -> stream.varint()
                1 -> stream.takeExactly(8)
                2 -> stream.takeExactly(stream.varint().also { if (it !in 0..stream.available().toLong()) malformed() }.toInt())
                5 -> stream.takeExactly(4)
                else -> malformed()
            }
        }
    }
    fun int(k: Int) = values[k] as? Long
    fun bytes(k: Int) = values[k] as? ByteArray
    fun text(k: Int) = bytes(k)?.decodeToString()
    fun message(k: Int) = bytes(k)?.let(::Fields)
}

// Server-issued state is scoped to one active media transfer. No values are
// logged, attached to watch requests or reused after a network restart.
private class StreamContexts {
    private val values = linkedMapOf<Long, ByteArray>()
    private val active = hashSetOf<Long>()

    fun update(raw: ByteArray) {
        val state = Fields(raw)
        val type = state.int(1)?.takeIf { it in 0..Int.MAX_VALUE.toLong() } ?: malformed()
        val value = state.bytes(3) ?: return
        if (value.size > 16384 || (type !in values && values.size >= 64)) malformed()
        if (type in values && state.int(5) == 2L) return
        values[type] = value
        if (state.int(4) == 1L) active.add(type)
    }

    fun policy(raw: ByteArray) {
        fun apply(field: Long, type: Long) {
            if (type !in 0..Int.MAX_VALUE.toLong()) malformed()
            when (field) {
                1L -> active.add(type)
                2L -> active.remove(type)
                3L -> { active.remove(type); values.remove(type) }
            }
            if (active.size > 64) malformed()
        }
        val input = ByteArrayInputStream(raw)
        while (input.available() > 0) {
            val key = input.varint()
            val field = key ushr 3
            when (key and 7) {
                0L -> apply(field, input.varint())
                2L -> {
                    val size = input.varint()
                    if (size !in 0..input.available().toLong()) malformed()
                    val packed = ByteArrayInputStream(input.takeExactly(size.toInt()))
                    while (packed.available() > 0) apply(field, packed.varint())
                }
                else -> throw ComplexAudioStream()
            }
        }
    }

    fun addTo(request: Proto) {
        for ((type, value) in values) {
            if (type in active) request.message(5) { int(1, type); bytes(2, value) }
            else request.int(6, type)
        }
    }
}

private class Proto : ByteArrayOutputStream() {
    private fun varint(value: Long) {
        var remaining = value
        while (remaining ushr 7 != 0L) {
            write(remaining.toInt() or 128)
            remaining = remaining ushr 7
        }
        write(remaining.toInt())
    }
    fun int(k: Int, value: Long) { varint(8L * k); varint(value) }
    fun bytes(k: Int, value: ByteArray) { varint(8L * k + 2); varint(value.size.toLong()); write(value) }
    fun message(k: Int, content: Proto.() -> Unit) = bytes(k, Proto().apply(content).toByteArray())
}

internal class ComplexAudioStream : Exception()
internal class NativeAudioSegments(
    private val videoId: String, version: String, configuration: String, format: JsonObject,
) {
    private fun JsonObject.field(name: String) = (get(name) as? JsonPrimitive)?.content
    private val itag = format.field("itag")?.toLongOrNull() ?: malformed()
    private val modified = format.field("lastModified")?.toLongOrNull()
    private val tags = format.field("xtags").orEmpty()
    private val language = (format["audioTrack"] as? JsonObject)?.field("id")
    private val channels = format.field("audioChannels")?.toLongOrNull()?.coerceIn(1, 8) ?: 2L
    private val drc = format.field("isDrc") == "true"
    private val voice = format.field("isVb") == "true"
    private val codec = if (format.field("mimeType").orEmpty().startsWith("audio/webm")) 3L else 1L
    private val config = try {
        if (configuration.length > 1_500_000) malformed()
        Base64.getUrlDecoder().decode(configuration.replace('+','-').replace('/','_'))
    } catch (_: IllegalArgumentException) { malformed() }
    private val client = Proto().apply { int(16, 1); bytes(17, version.encodeToByteArray()) }.toByteArray()
    private val desired = Proto().apply {
        int(1, itag)
        modified?.let { int(2, it) }
        if (tags.isNotEmpty()) bytes(3, tags.encodeToByteArray())
    }.toByteArray()
    private var initialized: ByteArray? = null
    private var continuation: ByteArray? = null
    private val contexts = StreamContexts()
    private var endSegment = -1L
    private var firstSegment = -1L
    private var lastSegment = -1L
    private var start = 0L
    private var position = 0L
    private var hasInit = false
    private val buffer = ByteArray(49_152)
    var written: Long = 0
        private set
    var redirect: HttpUrl? = null
        private set
    var delayMs: Long = 0L
        private set
    val finished get() = lastSegment >= 0 && lastSegment == endSegment

    fun request(elapsed: Long): ByteArray = Proto().apply {
        message(1) {
            int(22, 0); int(23, written * 8000 / elapsed.coerceAtLeast(1))
            int(28, position); int(29, elapsed); int(34, 2); int(36, elapsed)
            message(38) {
                message(2) { int(1, codec); int(2, channels); int(6, 0) }
                int(5, 3)
            }
            int(39, elapsed); int(40, 1); int(46, if (drc) 1 else 0)
            language?.let { bytes(69, it.encodeToByteArray()) }
            int(71, 1); int(76, if (voice) 1 else 0); int(85, 0)
        }
        initialized?.let { bytes(2, it) }
        if (lastSegment >= 0) message(3) {
            bytes(1, initialized ?: desired); int(2, start); int(3, position - start)
            int(4, firstSegment); int(5, lastSegment)
            message(6) { int(1, start); int(2, position - start); int(3, 1000) }
        }
        bytes(5, config); bytes(16, desired)
        message(19) { bytes(1, client); continuation?.let { bytes(3, it) }; contexts.addTo(this) }
    }.toByteArray()

    private fun matches(id: String?, format: Fields?): Boolean {
        if (id != null && id != videoId) return false
        if (format == null) return true
        return format.int(1) == itag && format.text(3).orEmpty() == tags &&
            (modified == null || format.int(2) == null || format.int(2) == modified)
    }

    // A single audio stream is sequential. Atypical interleaved responses are handed
    // back to the bundled general reader, never joined into an unverified file.
    fun accept(input: InputStream, output: OutputStream) {
        redirect = null
        delayMs = 0L
        var active: Fields? = null
        var chunkBytes = 0L
        var skip = false
        var inputSize = 0L
        var count = 0
        while (true) {
            val first = input.read()
            if (first < 0) break
            val type = input.ump(first)
            val size = input.ump()
            inputSize += size
            if (++count > 100_000 || inputSize > 260L * 1024 * 1024) malformed()
            when (type) {
                20 -> {
                    if (active != null) throw ComplexAudioStream()
                    val h = Fields(input.takeExactly(size))
                    val isInit = h.int(8) == 1L
                    val segment = h.int(9) ?: 0L
                    if (!matches(h.text(2), h.message(13)) || h.int(3)?.let { it != itag } == true ||
                        h.text(5)?.let { it != tags } == true) malformed()
                    if (h.int(17)?.let { it != 0L } == true) throw ComplexAudioStream()
                    if (segment !in 0..Int.MAX_VALUE.toLong()) malformed()
                    skip = if (isInit) hasInit else segment <= lastSegment
                    if (!skip && (isInit && lastSegment >= 0 || !isInit &&
                            (lastSegment >= 0 && segment != lastSegment + 1 || lastSegment < 0 && segment > 1))) malformed()
                    active = h
                    chunkBytes = 0
                }
                21 -> {
                    if (size <= 1 || input.octet().toLong() != (active?.int(1) ?: 0L) || active == null) malformed()
                    var remaining = size - 1
                    if (written + remaining > 256L * 1024 * 1024) throw DownloadFailure(DownloadError.FILE_LIMIT)
                    while (remaining > 0) {
                        val n = input.read(buffer, 0, minOf(remaining, buffer.size))
                        if (n <= 0) malformed()
                        if (!skip) {
                            try { output.write(buffer, 0, n) }
                            catch (_: java.io.IOException) { throw DownloadFailure(DownloadError.STORAGE) }
                            written += n
                        }
                        chunkBytes += n
                        remaining -= n
                    }
                }
                22 -> {
                    val h = active ?: malformed()
                    if (size != 1 || input.octet().toLong() != (h.int(1) ?: 0L) || chunkBytes == 0L ||
                        h.int(14)?.let { it > 0 && it != chunkBytes } == true) malformed()
                    if (!skip) {
                        if (h.int(8) == 1L) hasInit = true else {
                            val range = h.message(15)
                            val scale = range?.int(3)?.takeIf { it > 0 }
                            fun ms(ticks: Long?) = if (ticks == null || scale == null) null else
                                (ticks.toDouble() * 1000 / scale).toLong()
                            val at = h.int(11) ?: ms(range?.int(1)) ?: position
                            val duration = h.int(12) ?: ms(range?.int(2)) ?: 0L
                            if (at !in 0..86_400_000L || duration !in 0..86_400_000L) malformed()
                            lastSegment = h.int(9) ?: 0L
                            if (firstSegment < 0) { firstSegment = lastSegment; start = at }
                            position = maxOf(position, at + duration)
                        }
                    }
                    active = null
                }
                35 -> {
                    val policy = Fields(input.takeExactly(size))
                    continuation = policy.bytes(7)
                    delayMs = policy.int(4)?.coerceAtLeast(0) ?: 0
                    if (delayMs > 30_000) throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = delayMs)
                }
                42 -> {
                    val info = Fields(input.takeExactly(size))
                    if (!matches(info.text(1), info.message(2))) malformed()
                    initialized = info.bytes(2) ?: malformed()
                    endSegment = info.int(4) ?: throw ComplexAudioStream()
                }
                43 -> redirect = Fields(input.takeExactly(size)).text(1)?.toHttpUrlOrNull()?.takeIf(::youtubeMedia) ?: malformed()
                44 -> throw PluginFailure(PluginIssue.UNAVAILABLE)
                45, 46, 69 -> throw ComplexAudioStream()
                57 -> contexts.update(input.takeExactly(size))
                58 -> if ((Fields(input.takeExactly(size)).int(1) ?: 0) >= 2) throw PluginFailure(PluginIssue.RESTRICTED)
                59 -> contexts.policy(input.takeExactly(size))
                else -> input.takeExactly(size)
            }
        }
        if (active != null) malformed()
    }
}
