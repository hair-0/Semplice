package app.semplice.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference

// Only the foreground full player subscribes. The wallpaper player uses the default renderers.
internal object SpectrumAudio {
    private val subscription = AtomicReference<Subscription?>()
    class Subscription {
        @Volatile var capture = SpectrumCapture()
            internal set
        fun close() { subscription.compareAndSet(this, null) }
    }
    fun open() = Subscription().also { subscription.set(it) }
    fun clear() { subscription.get()?.capture = SpectrumCapture() }
    fun capture() = subscription.get()?.capture
}

@OptIn(UnstableApi::class)
internal class SpectrumRenderers(context: Context, private val mix: MixProcessor = MixProcessor(), private val showSpectrum: Boolean = true) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val tap = object : TeeAudioProcessor.AudioBufferSink {
            var rate = 0
            var channels = 0
            var encoding = C.ENCODING_INVALID
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                rate = sampleRateHz
                channels = channelCount
                this.encoding = encoding
                SpectrumAudio.clear()
            }

            override fun handleBuffer(buffer: ByteBuffer) {
                val consumer = SpectrumAudio.capture() ?: return
                if (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) {
                    consumer.read(buffer.order(ByteOrder.LITTLE_ENDIAN), rate, channels, encoding == C.ENCODING_PCM_FLOAT)
                }
            }
        }
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioTrackProvider { config, attributes, session, ctx ->
                DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session, ctx).also { mix.track = it }
            }
            .setAudioProcessors(if (showSpectrum) arrayOf(mix, TeeAudioProcessor(tap)) else arrayOf(mix)).build()
    }
}
