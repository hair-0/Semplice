package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.CoverPresentation
import app.semplice.player.playback.*
import kotlinx.coroutines.*
import kotlin.math.exp

private val CoverPresentation.label get() = when (this) {
    CoverPresentation.STATIC -> R.string.cover_still
    CoverPresentation.VINYL -> R.string.cover_vinyl
    CoverPresentation.SPECTRUM -> R.string.cover_spectrum
}

@Composable
internal fun CoverPresentationOptions(model: MainViewModel, close: (() -> Unit)? = null) {
    val selected = LocalStyleSettings.current.visual.coverPresentation
    Column {
        AppearanceHeading(stringResource(R.string.cover_presentation))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(CoverPresentation.entries) { mode ->
                ChoicePill(stringResource(mode.label), selected == mode, {
                    model.editVisual { it.copy(coverPresentation = mode) }
                    close?.invoke()
                }, Modifier.testTag("cover-mode-${mode.name}"))
            }
        }
        ScriptText(stringResource(R.string.cover_mode_hint), Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.caption, color = supportingColor())
    }
}

@Composable
internal fun PlayerCoverPresentation(model: MainViewModel, now: NowPlaying, art: Bitmap?, ink: Color, visible: Boolean, modifier: Modifier) {
    val mode = LocalStyleSettings.current.visual.coverPresentation
    var choosing by remember { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = visible && mode != CoverPresentation.STATIC && lifecycle == Lifecycle.State.RESUMED && allowWallpaperMotion()
    val playing = now.showPause && !now.buffering && !now.error
    Box(modifier.clickable(onClickLabel = stringResource(R.string.cover_presentation)) { choosing = true },
        contentAlignment = Alignment.Center) {
        key(now.song?.entryId) {
            if (mode == CoverPresentation.VINYL) {
                Vinyl(art, ink, active, playing)
            } else {
                val shape = artworkShape()
                CoverImage(art, Modifier.fillMaxSize().clip(shape), fallbackInk = ink)
                if (mode == CoverPresentation.SPECTRUM && active && playing && now.volume > 0f) {
                    FrequencyBands(shape)
                }
            }
        }
    }
    if (choosing) GlassAlert({ choosing = false }, text = {
        CoverPresentationOptions(model) { choosing = false }
    }, confirmButton = { PillAction({ choosing = false }) { ScriptText(stringResource(R.string.done)) } })
}

@Composable
private fun Vinyl(art: Bitmap?, ink: Color, active: Boolean, playing: Boolean) {
    var angle by remember { mutableFloatStateOf(0f) }
    var speed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active, playing) {
        if (!active) { speed = 0f; return@LaunchedEffect }
        var previous = withFrameNanos { it }
        while (playing || speed > .005f) {
            val frame = withFrameNanos { it }
            val elapsed = ((frame - previous) * 1e-9f).coerceAtMost(.1f)
            previous = frame
            speed += ((if (playing) 1f else 0f) - speed) * (1f - exp(-elapsed * 6f))
            angle = (angle + elapsed * 32f * speed) % 360f
        }
        speed = 0f
    }
    Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0xff141419)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            drawCircle(Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(.19f), Color.Transparent,
                Color.Transparent, Color.White.copy(.14f), Color.Transparent, Color.Transparent)))
            repeat(28) { i ->
                drawCircle(Color.White.copy(if (i % 6 == 0) .16f else .065f),
                    radius * (.565f + i * .0148f), style = Stroke(.6.dp.toPx()))
            }
            drawCircle(ink.copy(.28f), radius - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
        }
        CoverImage(art, Modifier.fillMaxSize(.55f).graphicsLayer { rotationZ = angle }.clip(CircleShape), Color.White)
        Canvas(Modifier.fillMaxSize(.04f)) {
            drawCircle(Color(0xff141419))
            drawCircle(Color.White.copy(.75f), style = Stroke(.8.dp.toPx()))
        }
    }
}

@Composable
private fun FrequencyBands(shape: Shape) {
    var data by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) {
        val subscription = SpectrumAudio.open()
        try {
            withContext(Dispatchers.Default) {
                val analyzer = SpectrumAnalyzer()
                var previous = subscription.capture
                var idle = 0
                while (isActive) {
                    val capture = subscription.capture
                    if (capture !== previous) { previous = capture; data = null }
                    val frame = capture.poll(analyzer)
                    if (frame != null && subscription.capture === capture) {
                        idle = 0
                        val old = data
                        if (old != null) for (i in frame.indices) {
                            val gain = if (frame[i] > old[i]) .73f else .23f
                            frame[i] = old[i] + (frame[i] - old[i]) * gain
                        }
                        data = frame
                    } else if (++idle >= 12) data = null // Passthrough and offload may have no PCM.
                    delay(34)
                }
            }
        } finally { subscription.close() }
    }
    val accent = LocalDecorativeAccent.current
    Canvas(Modifier.fillMaxSize().clip(shape).testTag("spectrum")) {
        val levels = data ?: return@Canvas
        drawRect(Color.Black.copy(alpha = .52f))
        val slot = size.width * .88f / levels.size
        val width = slot * .65f
        val bar = Brush.verticalGradient(listOf(lerp(accent, Color.White, .25f), Color.White, lerp(accent, Color.White, .25f)))
        levels.forEachIndexed { i, value ->
            val height = width + value * size.height * .68f
            drawRoundRect(bar, Offset(size.width * .06f + (i + .5f) * slot - width / 2f, (size.height - height) / 2f),
                Size(width, height), CornerRadius(width / 2f))
        }
    }
}
