package app.semplice.player.design

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.semplice.player.data.SpectrumStyle
import app.semplice.player.playback.SpectrumAnalyzer
import app.semplice.player.playback.SpectrumAudio
import app.semplice.player.playback.SpectrumEnvelope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Behind the identity text only. Does not contribute size, a hit target or a surface. */
@Composable
internal fun SpectrumBackdrop(
    playing: Boolean, style: SpectrumStyle, opacity: Int, ink: Color, accent: Color, modifier: Modifier,
) {
    val envelope = remember { SpectrumEnvelope() }
    val wake = remember { Channel<Unit>(Channel.CONFLATED) }
    var tick by remember { mutableIntStateOf(0) }

    // There is a single PCM consumer in the whole process. Release it immediately on
    // pause, while the last visible bars decay independently on the UI frame clock.
    LaunchedEffect(playing) {
        fun submit(frame: FloatArray?) {
            envelope.submit(frame)
            if (envelope.moving) wake.trySend(Unit)
        }
        if (!playing) {
            submit(null)
            return@LaunchedEffect
        }
        val subscription = SpectrumAudio.open()
        try {
            val analyzer = SpectrumAnalyzer()
            var idle = 0
            while (isActive) {
                val capture = subscription.capture
                val frame = withContext(Dispatchers.Default) { capture.poll(analyzer) }
                if (frame != null && capture === subscription.capture) {
                    idle = 0
                    submit(frame)
                } else if (++idle == 5) {
                    submit(null)
                }
                delay(if (idle > 16) 150L else 27L)
            }
        } finally {
            // An old FFT job can finish cancellation after playback has resumed.
            // Only the new effect may modify the envelope in that case.
            subscription.close()
        }
    }
    LaunchedEffect(envelope) {
        while (isActive) {
            wake.receive()
            if (!envelope.moving) continue
            var previous = withInfiniteAnimationFrameNanos { it }
            while (envelope.moving) {
                val current = withInfiniteAnimationFrameNanos { it }
                envelope.advance((current - previous) * .000001f)
                previous = current
                tick++
            }
        }
    }
    // Cap alpha when the foreground and the chosen accent are close in luminance.
    val maxAlpha = if (kotlin.math.abs(ink.luminance() - accent.luminance()) < .12f) .19f else .35f
    val color = accent.copy(alpha = min(opacity.coerceIn(5, 35) / 100f, maxAlpha))
    Box(modifier.testTag("spectrum").graphicsLayer().drawWithCache {
        val count = (size.width / 4.2.dp.toPx()).roundToInt().coerceIn(64, 96)
        val step = size.width / count
        val base = size.height * .94f
        val height = size.height * .85f
        val dotStep = maxOf(2.5.dp.toPx(), step * .84f)
        val diameter = min(2.3.dp.toPx(), dotStep * .67f)
        val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeWidth = diameter
            this.color = color.toArgb()
        }
        val dots = if (style == SpectrumStyle.DOTS) FloatArray(2 * count * (ceil(height / dotStep).toInt() + 1)) else null
        val wave = Path()
        val wash = Brush.verticalGradient(listOf(color.copy(alpha = color.alpha * .68f), Color.Transparent))
        val edge = Stroke(1.65.dp.toPx())
        onDrawBehind {
            if (tick == 0 || size.isEmpty()) return@onDrawBehind
            var used = 0
            var any = false
            wave.reset()
            for (i in 0 until count) {
                val x = (i + .5f) * step
                val extent = envelope.sample(i.toFloat() / (count - 1)) * height
                if (extent >= diameter * .5f) any = true
                when (style) {
                    SpectrumStyle.DOTS -> {
                        var y = base
                        val points = requireNotNull(dots)
                        while (y > base - extent + diameter * .5f) {
                            points[used++] = x
                            points[used++] = y
                            y -= dotStep
                        }
                    }
                    SpectrumStyle.BARS -> if (extent >= diameter * .5f) {
                        drawLine(color, Offset(x, base), Offset(x, base - extent), diameter, StrokeCap.Round)
                    }
                    SpectrumStyle.WAVE -> {
                        if (i == 0) wave.moveTo(x, base - extent) else wave.lineTo(x, base - extent)
                    }
                }
            }
            if (used > 0 && dots != null) drawContext.canvas.nativeCanvas.drawPoints(dots, 0, used, dotPaint)
            if (style == SpectrumStyle.WAVE && any) {
                drawPath(wave, color, style = edge)
                wave.lineTo(size.width - step * .5f, base)
                wave.lineTo(step * .5f, base)
                wave.close()
                drawPath(wave, wash)
            }
        }
    })
}
