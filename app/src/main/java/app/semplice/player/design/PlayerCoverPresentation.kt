package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.CoverPresentation
import app.semplice.player.data.SpectrumStyle
import kotlin.math.exp

private val SpectrumStyle.label get() = when (this) {
    SpectrumStyle.DOTS -> R.string.player_spectrum_dots
    SpectrumStyle.WAVE -> R.string.player_spectrum_wave
    SpectrumStyle.BARS -> R.string.player_spectrum_bars
}

@Composable
internal fun CoverPresentationOptions(model: MainViewModel, showHeading: Boolean = true) {
    val style = LocalStyleSettings.current.visual
    val vinyl = style.coverPresentation == CoverPresentation.VINYL
    Column(Modifier.fillMaxWidth()) {
        if (showHeading) AppearanceHeading(stringResource(R.string.cover_presentation))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(CoverPresentation.STATIC, CoverPresentation.VINYL).forEach { mode ->
                ChoicePill(stringResource(if (mode == CoverPresentation.STATIC) R.string.cover_still else R.string.cover_vinyl),
                    style.coverPresentation == mode, { model.editVisual { it.copy(coverPresentation = mode) } },
                    Modifier.weight(1f).testTag("cover-mode-${mode.name}"))
            }
        }
        if (!vinyl) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ScriptText(stringResource(R.string.player_cover_shape), Modifier.weight(1f))
                listOf(false, true).forEach { circle ->
                    ChoicePill(stringResource(if (circle) R.string.player_circle else R.string.player_square),
                        style.playerCoverIsRound == circle, {
                            model.editVisual { it.copy(playerRoundCover = circle, playerCoverRadius = it.playerRadius) }
                        }, Modifier.testTag("large-cover-round-$circle"))
                }
            }
            if (!style.playerCoverIsRound) ValueSlider(stringResource(R.string.player_cover_radius),
                style.playerRadius, 0..40, " dp", { radius ->
                    model.editVisual { it.copy(playerCoverRadius = radius, playerRoundCover = false) }
                }, "large-cover-radius")
        }
        SwitchRow(stringResource(R.string.cover_spectrum), null, style.spectrumEnabled, true, "cover-spectrum") { enabled ->
            model.editVisual { if (vinyl) it.copy(vinylSpectrum = enabled) else it.copy(staticSpectrum = enabled) }
        }
        if (style.spectrumEnabled) {
            var expanded by rememberSaveable(vinyl) { mutableStateOf(false) }
            FoldPill(stringResource(R.string.player_spectrum_type) + "    " + stringResource(style.spectrumStyle.label),
                expanded, { expanded = !expanded }, Modifier.fillMaxWidth().testTag("spectrum-options"))
            if (expanded) SpectrumStyle.entries.forEach { type ->
                ChoicePill(stringResource(type.label), style.spectrumStyle == type, {
                    model.editVisual { it.copy(spectrumStyle = type) }
                    expanded = false
                }, Modifier.fillMaxWidth().testTag("spectrum-${type.name}"))
            }
            Spacer(Modifier.height(8.dp))
            ValueSlider(stringResource(R.string.player_spectrum_opacity), style.spectrumOpacity.coerceIn(5, 35),
                5..35, "%", { opacity -> model.editVisual { it.copy(spectrumOpacity = opacity) } }, "spectrum-opacity")
        }
    }
}

@Composable
internal fun PlayerCoverPresentation(model: MainViewModel, entry: String?, art: Bitmap?, ink: Color,
    active: Boolean, playing: Boolean, position: State<Long>, durationMs: Long, modifier: Modifier) {
    val style = LocalStyleSettings.current.visual
    var choosing by rememberSaveable { mutableStateOf(false) }
    Box(modifier.clickable(onClickLabel = stringResource(R.string.cover_presentation)) { choosing = true },
        contentAlignment = Alignment.Center) {
        if (style.coverPresentation == CoverPresentation.VINYL) {
            Vinyl(entry, art, ink, active, playing, position, durationMs)
        } else {
            val shape = if (style.playerCoverIsRound) CircleShape else RoundedCornerShape(style.playerRadius.dp)
            CoverImage(art, Modifier.fillMaxSize().clip(shape), fallbackInk = ink)
        }
    }
    if (choosing) GlassAlert({ choosing = false }, title = {
        ScriptText(stringResource(R.string.cover_presentation))
    }, text = {
        CoverPresentationOptions(model, showHeading = false)
    }, confirmButton = { PillAction({ choosing = false }, Modifier.testTag("cover-done")) { ScriptText(stringResource(R.string.done)) } })
}

@Composable
private fun Vinyl(entry: String?, art: Bitmap?, ink: Color, active: Boolean, playing: Boolean,
    position: State<Long>, durationMs: Long) {
    var angle by remember { mutableFloatStateOf(0f) }
    var speed by remember { mutableFloatStateOf(0f) }
    val engagement = remember { Animatable(0f) }
    var last by remember { mutableStateOf(entry) }
    LaunchedEffect(entry, active, playing) {
        if (!active) {
            speed = 0f
            engagement.snapTo(0f)
            return@LaunchedEffect
        }
        if (last != entry) {
            engagement.animateTo(0f, tween(230))
            speed = 0f
            angle = 0f
            last = entry
        }
        engagement.animateTo(if (playing) 1f else 0f, tween(410))
    }
    LaunchedEffect(active, playing) {
        if (!active) return@LaunchedEffect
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
    Tonearm(engagement.asState(), position, durationMs, active)
}

// The stylus traces an arc from the lead-in groove to just outside the label.
internal fun stylusAngle(progress: Float, contact: Float): Float =
    84f + (6f + 16.5f * progress.coerceIn(0f, 1f)) * contact.coerceIn(0f, 1f)

@Composable
private fun Tonearm(contact: State<Float>, position: State<Long>, durationMs: Long, active: Boolean) {
    val fraction = animateFloatAsState(if (active) playbackFraction(position.value, durationMs) else 0f,
        animationSpec = tween(190), label = "groove")
    val accent = LocalDecorativeAccent.current
    Canvas(Modifier.fillMaxSize().testTag("vinyl-tonearm")) {
        val unit = size.minDimension
        val pivot = Offset(unit * .886f, unit * .118f)
        val down = contact.value
        val shadow = Color.Black.copy(.35f)
        val dark = Color(0xff272831)
        val bright = Color(0xffe1e3e8)
        val steel = Color(0xff848790)
        drawCircle(shadow, unit * .082f, pivot + Offset(0f, unit * .012f))
        drawCircle(dark, unit * .079f, pivot)
        drawCircle(steel, unit * .067f, pivot, style = Stroke(unit * .003f))
        rotate(stylusAngle(fraction.value, down), pivot) {
            fun pt(x: Float, y: Float = 0f) = pivot + Offset(unit * x, unit * y)
            val lift = .008f + .014f * (1f - down)
            // Counterweight, brushed two-tone shaft, cartridge and small brass contact.
            drawLine(shadow, pt(.015f, -lift), pt(.61f, -lift), .034f * unit, StrokeCap.Round)
            drawLine(dark, pt(-.09f), pt(.57f), .029f * unit, StrokeCap.Round)
            drawLine(steel, pt(-.09f), pt(.57f), .022f * unit, StrokeCap.Round)
            drawLine(bright, pt(-.09f, .004f), pt(.57f, .004f), .009f * unit, StrokeCap.Round)
            drawRoundRect(steel, pt(-.094f, -.037f), Size(unit * .035f, unit * .074f), CornerRadius(unit * .009f))
            drawRoundRect(dark, pt(.525f, -.027f), Size(unit * .091f, unit * .054f), CornerRadius(unit * .011f))
            drawLine(steel, pt(.54f, .016f), pt(.597f, .016f), .004f * unit, StrokeCap.Round)
            drawLine(accent, pt(.579f, -.024f), pt(.579f, .024f), .011f * unit)
            drawCircle(Color(0xffddc589), .009f * unit, pt(.623f))
        }
        drawCircle(steel, unit * .047f, pivot)
        drawCircle(bright, unit * .035f, pivot)
        drawCircle(dark, unit * .014f, pivot)
    }
}
