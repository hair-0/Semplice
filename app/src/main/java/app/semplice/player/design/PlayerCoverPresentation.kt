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
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.PlayerLayout
import app.semplice.player.data.CoverPresentation
import app.semplice.player.data.SpectrumStyle
import kotlin.math.exp

private val PlayerLayout.title get() = when (this) {
    PlayerLayout.CLASSIC -> R.string.epsilon_classic
    PlayerLayout.VINYL -> R.string.epsilon_record
    PlayerLayout.IMMERSIVE -> R.string.epsilon_immersive
    PlayerLayout.MINIMAL -> R.string.epsilon_minimal
}

private val SpectrumStyle.label get() = when (this) {
    SpectrumStyle.DOTS -> R.string.player_spectrum_dots
    SpectrumStyle.WAVE -> R.string.player_spectrum_wave
    SpectrumStyle.BARS -> R.string.player_spectrum_bars
}

@Composable
internal fun CoverPresentationOptions(model: MainViewModel, showHeading: Boolean = true) {
    val style = LocalStyleSettings.current.visual
    val vinyl = style.vinylCover
    Column(Modifier.fillMaxWidth()) {
        if (showHeading) AppearanceHeading(stringResource(R.string.cover_presentation))
        SelectionFold(stringResource(R.string.epsilon_player_layout), PlayerLayout.entries, style.playerLayout,
            { stringResource(it.title) }) { layout -> model.editVisual { it.copy(playerLayout = layout) } }
        if (style.playerLayout != PlayerLayout.VINYL) Row(Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            model.editVisual { if (it.vinylCover) it.copy(vinylSpectrum = enabled) else it.copy(staticSpectrum = enabled) }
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
        if (style.vinylCover) {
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
        var previous = withInfiniteAnimationFrameNanos { it }
        while (playing || speed > .005f) {
            val frame = withInfiniteAnimationFrameNanos { it }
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
    val graphite = Color(0xFF22242A)
    val nickel = Color(0xFFDADCE0)
    val gold = Color(0xFFC7A36B)
    val reflections = remember { listOf(Color(0xFF454951), nickel, Color.White, Color(0xFF969AA0),
        Color(0xFF484D53), Color(0xFFBBBEC3), Color(0xFF434850)) }
    Canvas(Modifier.fillMaxSize().testTag("vinyl-tonearm")) {
        val unit = size.minDimension
        val pivot = Offset(unit * .886f, unit * .118f)
        val down = contact.value
        val shadow = Color.Black.copy(.33f)
        // The base stays fixed. The yoke, counterweight and cartridge move together.
        val dial = Brush.sweepGradient(reflections, pivot)
        drawCircle(shadow, unit * .080f, pivot + Offset(0f, unit * .009f))
        drawCircle(dial, unit * .076f, pivot)
        drawCircle(graphite, unit * .071f, pivot)
        drawCircle(dial, unit * .062f, pivot, style = Stroke(unit * .0035f))
        repeat(15) { index ->
            rotate(15f + index * 10f, pivot) {
                drawLine(nickel, pivot + Offset(unit * .053f, 0f), pivot + Offset(unit * .059f, 0f), unit * .0017f)
            }
        }
        rotate(stylusAngle(fraction.value, down), pivot) {
            fun point(x: Float, y: Float = 0f) = pivot + Offset(unit * x, unit * y)
            val lift = .007f + .015f * (1f - down)
            val shaft = Path().apply {
                moveTo(point(-.10f).x, pivot.y)
                lineTo(point(.315f).x, pivot.y)
                cubicTo(point(.397f).x, pivot.y, point(.423f, -.065f).x, point(0f, -.065f).y,
                    point(.512f).x, point(0f, -.037f).y)
                lineTo(point(.57f).x, point(0f, -.017f).y)
            }
            val tube = Stroke(width = unit * .020f, cap = StrokeCap.Round)
            translate(top = -lift * unit) {
                drawPath(shaft, shadow, style = Stroke(unit * .023f, cap = StrokeCap.Round))
                drawLine(shadow, point(.54f, -.028f), point(.61f), unit * .045f, StrokeCap.Round)
            }
            drawPath(shaft, graphite, style = tube)
            drawPath(shaft, Brush.linearGradient(reflections, point(.02f), point(.51f)), style = Stroke(unit * .016f))
            translate(top = .004f * unit) {
                drawPath(shaft, Color.White.copy(.86f), style = Stroke(unit * .0037f))
            }
            fun sleeve(x: Float, width: Float, radius: Float) {
                val chrome = Brush.linearGradient(reflections, point(x, -radius), point(x, radius))
                drawRoundRect(chrome, point(x, -radius), Size(width * unit, radius * 2 * unit), CornerRadius(unit * .003f))
            }
            sleeve(-.105f, .052f, .036f)
            repeat(6) { index ->
                val x = -.099f + index * .004f
                drawLine(graphite.copy(.66f), point(x, -.035f), point(x, .035f), unit * .0015f)
            }
            sleeve(.049f, .030f, .015f)
            val head = point(.548f, -.025f)
            rotate(19f, head) {
                fun part(x: Float, y: Float) = head + Offset(unit * x, unit * y)
                val casing = Brush.linearGradient(listOf(Color(0xFF60626B), graphite, Color(0xFF080A0C)),
                    part(0f, -.023f), part(0f, .023f))
                drawLine(shadow, part(.04f, -.018f), part(.043f, -.061f), unit * .009f, StrokeCap.Round)
                drawLine(nickel, part(.04f, -.018f), part(.043f, -.061f), unit * .005f, StrokeCap.Round)
                drawRoundRect(casing, part(-.015f, -.023f), Size(.084f * unit, .046f * unit), CornerRadius(.006f * unit))
                drawRoundRect(gold, part(.057f, -.017f), Size(.013f * unit, .034f * unit), CornerRadius(.002f * unit))
                drawLine(nickel, part(.065f, .001f), part(.078f, .001f), unit * .003f)
                drawCircle(Color.White, unit * .0032f, part(.078f, .001f))
                for (y in listOf(-.011f, .011f)) {
                    drawCircle(nickel, .0057f * unit, part(.02f, y))
                    drawLine(graphite, part(.017f, y - .002f), part(.023f, y + .002f), unit * .0018f)
                }
            }
        }
        drawCircle(dial, unit * .045f, pivot)
        drawCircle(graphite, unit * .030f, pivot)
        drawCircle(dial, unit * .024f, pivot)
        drawCircle(graphite, unit * .008f, pivot)
    }
}
