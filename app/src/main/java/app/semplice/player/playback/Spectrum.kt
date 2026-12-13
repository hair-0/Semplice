package app.semplice.player.playback

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

internal const val BAND_COUNT = 32
internal const val FFT_SIZE = 2048

/**
 * One writer (the playback thread), one reader (the spectrum coroutine). Publish only
 * the latest complete window. Never block the decoder or retain a Media3 ByteBuffer.
 */
internal class SpectrumCapture {
    private class Window {
        val samples = FloatArray(FFT_SIZE)
        var rate = 0
    }
    private val ready = AtomicReference<Window?>()
    private val spare = AtomicReference<Window?>(Window())
    private var working = Window()
    private val ring = FloatArray(FFT_SIZE)
    private var index = 0
    private var untilNext = FFT_SIZE
    private var lastRate = 0

    fun read(input: ByteBuffer, rate: Int, channels: Int, floating: Boolean) {
        if (channels !in 1..32 || rate !in 8000..384000) return
        if (lastRate != rate) {
            index = 0
            untilNext = FFT_SIZE
            lastRate = rate
        }
        val stride = channels * if (floating) 4 else 2
        while (input.remaining() >= stride) {
            var sample = 0f
            repeat(channels) {
                sample += if (floating) input.float.coerceIn(-1f, 1f) else input.short / 32768f
            }
            ring[index] = if (sample.isFinite()) sample / channels else 0f
            index = (index + 1) % FFT_SIZE
            if (--untilNext != 0) continue
            untilNext = rate / 30
            val next = spare.getAndSet(null) ?: ready.getAndSet(null) ?: continue
            ring.copyInto(working.samples, 0, index)
            ring.copyInto(working.samples, FFT_SIZE - index, 0, index)
            working.rate = rate
            ready.getAndSet(working)?.let { spare.set(it) }
            working = next
        }
    }

    fun poll(analyzer: SpectrumAnalyzer): FloatArray? {
        val frame = ready.getAndSet(null) ?: return null
        return try { analyzer.analyze(frame.samples, frame.rate) } finally { spare.set(frame) }
    }
}

/** Hann window, radix-2 transform and octave-like bands, normalized to a fixed dB scale.
 * Radix-2 implementation adapted from Project Nayuki (MIT, see assets/licenses/NOTICE.txt). */
internal class SpectrumAnalyzer {
    private val real = DoubleArray(FFT_SIZE)
    private val imag = DoubleArray(FFT_SIZE)
    private val window = DoubleArray(FFT_SIZE) { 0.5 - .5 * cos(2 * PI * it / (FFT_SIZE - 1)) }
    private val cosines = DoubleArray(FFT_SIZE / 2) { cos(2 * PI * it / FFT_SIZE) }
    private val sines = DoubleArray(FFT_SIZE / 2) { sin(2 * PI * it / FFT_SIZE) }
    private val reversed = IntArray(FFT_SIZE) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(FFT_SIZE)) }

    fun analyze(samples: FloatArray, rate: Int): FloatArray {
        for (i in real.indices) {
            real[reversed[i]] = samples[i] * window[i]
            imag[i] = 0.0
        }
        var half = 1
        while (half < FFT_SIZE) {
            val span = half * 2
            val stride = FFT_SIZE / span
            for (start in real.indices step span) {
                for (j in 0 until half) {
                    val k = j * stride
                    val a = start + j
                    val b = a + half
                    val r = real[b] * cosines[k] + imag[b] * sines[k]
                    val i = imag[b] * cosines[k] - real[b] * sines[k]
                    real[b] = real[a] - r
                    imag[b] = imag[a] - i
                    real[a] += r
                    imag[a] += i
                }
            }
            half = span
        }
        val levels = FloatArray(BAND_COUNT)
        val top = min(18_000.0, rate / 2.0)
        // Shift the log axis to give the lowest bins distinct bands at common sample rates.
        val scale = BAND_COUNT / ln1p(top / 100)
        for (bin in 1..FFT_SIZE / 2) {
            val hz = bin * rate.toDouble() / FFT_SIZE
            if (hz > top) break
            val band = (ln1p(hz / 100) * scale).toInt().coerceAtMost(BAND_COUNT - 1)
            val amplitude = hypot(real[bin], imag[bin]) * 4 / FFT_SIZE
            if (amplitude > .001) levels[band] = max(levels[band], (1 + log10(amplitude) / 3).coerceAtMost(1.0).toFloat())
        }
        return levels
    }
}

/**
 * Main-thread envelope. Audio supplies 32 independent frequency bands at ~30 Hz.
 * Display timing is continuous, even if a decoder delivers its PCM in bursts.
 */
internal class SpectrumEnvelope {
    private val target = FloatArray(BAND_COUNT)
    private val level = FloatArray(BAND_COUNT)
    var moving = false
        private set

    fun submit(bands: FloatArray?) {
        if (bands == null) {
            target.fill(0f)
        } else {
            require(bands.size == BAND_COUNT)
            // A narrow kernel leaves space between distinct peaks in the spectrum.
            fun value(i: Int) = bands[i.coerceIn(0, BAND_COUNT - 1)]
                .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            for (i in target.indices) {
                val peak = value(i)
                target[i] = .7f * peak + .15f * (value(i - 1) + value(i + 1))
            }
        }
        // Repeated frames during silence and sustained notes do not need to
        // restart the frame clock once all bands have reached their targets.
        moving = level.indices.any { level[it] != target[it] }
    }

    fun advance(dtMillis: Float) {
        val dt = dtMillis.coerceIn(0f, 250f)
        val attack = 1f - exp(-dt / 45f)
        val release = 1f - exp(-dt / 180f)
        moving = false
        for (i in level.indices) {
            val gap = target[i] - level[i]
            if (abs(gap) < .001f) level[i] = target[i]
            else {
                level[i] += gap * if (gap > 0) attack else release
                moving = true
            }
        }
    }

    /** Cubic interpolation with overshoot constrained to each adjacent band pair. */
    fun sample(x: Float): Float {
        val p = x.coerceIn(0f, 1f) * level.lastIndex
        val i = p.toInt().coerceAtMost(level.lastIndex - 1)
        val t = p - i
        val a = level[(i - 1).coerceAtLeast(0)]
        val b = level[i]
        val c = level[i + 1]
        val d = level[(i + 2).coerceAtMost(level.lastIndex)]
        val v = b + .5f * t * ((c - a) + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)))
        return v.coerceIn(min(b, c), max(b, c))
    }
}
