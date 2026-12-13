package app.semplice.player.ai

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.RandomAccessFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun waveHeader(bytes: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16)
    putShort(1); putShort(1); putInt(16000); putInt(32000); putShort(2); putShort(16)
    put("data".toByteArray()); putInt(bytes)
}.array()

/** Decode through platform codecs. Keep exactly one two-minute 16 kHz mono chunk on disk. */
internal suspend fun splitSpeech(context: Context, uri: Uri, chunk: File, send: suspend (Long) -> Unit) {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val index = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw AiFailure(AiIssue.AUDIO)
        extractor.selectTrack(index)
        val format = extractor.getTrackFormat(index)
        val decoder = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        codec = decoder
        decoder.configure(format, null, null, 0)
        decoder.start()
        val info = MediaCodec.BufferInfo()
        var inputEnded = false
        var samples = 0
        var elapsed = 0L
        var phase = 0
        var sum = 0L
        var count = 0
        var stalled = 0
        val cache = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
        RandomAccessFile(chunk, "rw").use { out ->
            out.setLength(0); out.seek(44)
            fun flush() { out.write(cache.array(), 0, cache.position()); cache.clear() }
            suspend fun emit() {
                if (samples == 0) return
                flush(); out.seek(0); out.write(waveHeader(samples * 2))
                send(elapsed)
                elapsed += samples * 1000L / 16000
                samples = 0
                out.setLength(0); out.seek(44)
            }
            while (true) {
                currentCoroutineContext().ensureActive()
                if (++stalled > 1500) throw AiFailure(AiIssue.AUDIO)
                if (!inputEnded) {
                    val id = decoder.dequeueInputBuffer(10000)
                    if (id >= 0) {
                        val read = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(id)), 0)
                        inputEnded = read < 0
                        decoder.queueInputBuffer(id, 0, read.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                            if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!inputEnded) extractor.advance()
                    }
                }
                val id = decoder.dequeueOutputBuffer(info, 10000)
                if (id < 0) continue
                stalled = 0
                try {
                    if (info.size > 0) {
                        val cfg = decoder.outputFormat
                        val rate = cfg.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val channels = cfg.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val encoding = cfg.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        require(channels in 1..32 && rate in 4000..384000)
                        val floating = encoding == AudioFormat.ENCODING_PCM_FLOAT
                        require(floating || encoding == AudioFormat.ENCODING_PCM_16BIT)
                        val buffer = requireNotNull(decoder.getOutputBuffer(id)).order(ByteOrder.LITTLE_ENDIAN)
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        while (buffer.remaining() >= channels * (if (floating) 4 else 2)) {
                            var mix = 0L
                            repeat(channels) {
                                mix += if (floating) (buffer.float.coerceIn(-1f, 1f) * 32767).toLong() else buffer.short.toLong()
                            }
                            sum += mix / channels; count++
                            phase += 16000
                            if (phase >= rate) {
                                val sample = (sum / count).toShort()
                                sum = 0; count = 0
                                while (phase >= rate) {
                                    phase -= rate
                                    if (cache.remaining() < 2) flush()
                                    cache.putShort(sample)
                                    if (++samples == 120 * 16000) emit()
                                }
                            }
                        }
                    }
                } finally { decoder.releaseOutputBuffer(id, false) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            emit()
        }
    } finally {
        codec?.release()
        extractor.release()
    }
}
