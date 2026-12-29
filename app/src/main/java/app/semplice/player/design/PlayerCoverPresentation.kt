package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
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
        SectionHeader(stringResource(R.string.epsilon_player_layout))
        PlayerChoices(PlayerLayout.choices, style.playerLayout, { stringResource(it.title) }, { "cover-layout-" + it.name }) { layout ->
            model.editVisual { it.copy(playerLayout = layout) }
        }
        val t = labels()
        var editing by rememberSaveable { mutableStateOf(false) }
        val pack = if (MaterialTheme.colors.isLight) app.semplice.player.data.ThemePack.LIGHT else app.semplice.player.data.ThemePack.DARK
        val page = app.semplice.player.data.StylePage.PLAYER
        val settings = LocalStyleSettings.current
        SettingRow(t("播放背景", "Playback background"), pageSourceLabel(settings.snapshot(), page, pack),
            Glyph.Palette, "player-background") { editing = true }
        if (editing) PageEditor(model, settings, page) { editing = false }
        SectionHeader(stringResource(R.string.zeta_cover_type))
        PlayerChoices(listOf(CoverPresentation.STATIC, CoverPresentation.VINYL), style.coverPresentation, {
            stringResource(if (it == CoverPresentation.STATIC) R.string.cover_still else R.string.cover_vinyl)
        }, { "cover-mode-" + it.name }) { mode ->
            model.editVisual { it.copy(coverPresentation = mode) }
        }
        if (!vinyl) {
            SectionHeader(stringResource(R.string.player_cover_shape))
            PlayerChoices(listOf(false, true), style.playerCoverIsRound, {
                stringResource(if (it) R.string.player_circle else R.string.player_square)
            }, { "large-cover-round-$it" }) { circle ->
                model.editVisual { it.copy(playerRoundCover = circle, playerCoverRadius = it.playerRadius) }
            }
            if (!style.playerCoverIsRound) ValueSlider(stringResource(R.string.player_cover_radius),
                style.playerRadius, 0..40, " dp", { radius ->
                    model.editVisual { it.copy(playerCoverRadius = radius, playerRoundCover = false) }
                }, "large-cover-radius")
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow(stringResource(R.string.cover_spectrum), null, style.spectrumEnabled, true, "cover-spectrum") { enabled ->
            model.editVisual { if (it.vinylCover) it.copy(vinylSpectrum = enabled) else it.copy(staticSpectrum = enabled) }
        }
        if (style.spectrumEnabled) {
            var expanded by rememberSaveable(vinyl) { mutableStateOf(false) }
            FoldPill(stringResource(R.string.player_spectrum_type) + "    " + stringResource(style.spectrumStyle.label),
                expanded, { expanded = !expanded }, Modifier.fillMaxWidth().testTag("spectrum-options"))
            if (expanded) PlayerChoices(SpectrumStyle.entries, style.spectrumStyle,
                { stringResource(it.label) }, { "spectrum-" + it.name }) { type ->
                model.editVisual { it.copy(spectrumStyle = type) }
                expanded = false
            }
            Spacer(Modifier.height(8.dp))
            ValueSlider(stringResource(R.string.player_spectrum_opacity), style.spectrumOpacity.coerceIn(5, 35),
                5..35, "%", { opacity -> model.editVisual { it.copy(spectrumOpacity = opacity) } }, "spectrum-opacity")
        }
    }
}

@Composable
internal fun PlayerCoverPresentation(configure: () -> Unit, entry: String?, art: Bitmap?, ink: Color,
    active: Boolean, playing: Boolean, position: State<Long>, durationMs: Long, modifier: Modifier) {
    val style = LocalStyleSettings.current.visual
    Box(modifier.clickable(onClickLabel = stringResource(R.string.cover_presentation), onClick = configure),
        contentAlignment = Alignment.Center) {
        if (style.vinylCover) {
            Vinyl(entry, art, ink, active, playing, position, durationMs)
        } else {
            val shape = if (style.playerCoverIsRound) CircleShape else RoundedCornerShape(style.playerRadius.dp)
            val immersive = style.playerLayout == PlayerLayout.IMMERSIVE
            // The mark is also visible over photos and animated wallpapers. Bound
            // the contrast of the empty sleeve without tinting real album artwork.
            val paper = if (art == null) Modifier.background(MaterialTheme.colors.background.copy(alpha = .72f))
                else Modifier
            CoverImage(art, Modifier.fillMaxSize().then(if (immersive) Modifier.shadow(12.dp, shape) else Modifier)
                .clip(shape).then(paper), fallbackInk = ink)
        }
    }
}

@Composable
internal fun CoverAppearancePanel(model: MainViewModel, close: () -> Unit) {
    DetailPanel(stringResource(R.string.cover_presentation), close,
        footer = {
            PillAction(close, Modifier.testTag("cover-done")) { ScriptText(stringResource(R.string.done)) }
        }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            CoverPresentationOptions(model, showHeading = false)
        }
    }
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
    Box(Modifier.fillMaxSize().shadow(10.dp, CircleShape).background(Color(0xff141419)), contentAlignment = Alignment.Center) {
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
    TonearmHardware(contact, fraction)
}

// Geometry is built once per size. Only the layer transforms depend on the clock and lift animation.
@Composable
private fun TonearmHardware(contact: State<Float>, fraction: State<Float>) {
    Box(Modifier.fillMaxSize().testTag("vinyl-tonearm").drawWithCache {
        val unit = size.minDimension
        val pivot = Offset(unit * .886f, unit * .118f)
        fun point(x: Float, y: Float = 0f) = pivot + Offset(unit * x, unit * y)
        fun sizeOf(x: Float, y: Float) = Size(x * unit, y * unit)
        fun radius(r: Float) = CornerRadius(unit * r)
        val light = Color(0xffe4e6ea)
        val dark = Color(0xff262830)
        val carbon = Color(0xff11131a)
        val shadow = Color.Black.copy(alpha = .24f)
        val gold = Color(0xffc69b59)
        val metal = listOf(Color(0xff60646b), Color(0xffb9bdc2), Color(0xfffbfbfd),
            Color(0xffb3b6bc), Color(0xff70767f), Color(0xff454951))
        val mountingBlock = Brush.linearGradient(listOf(dark, Color(0xff484c55), carbon), point(-.038f, -.035f), point(.038f, .035f))
        val hinge = Brush.linearGradient(metal, point(-.016f), point(.016f))
        val cap = Brush.linearGradient(metal, point(0f, -.024f), point(0f, .024f))
        val barrel = Brush.linearGradient(metal, point(0f, -.012f), point(0f, .012f))
        val cartridge = Brush.linearGradient(listOf(Color(0xff44474d), carbon, Color(0xff292b30)),
            point(0f, -.037f), point(0f, -.008f))
        val shaft = Path().apply {
            moveTo(point(-.087f).x, pivot.y)
            lineTo(point(.259f).x, pivot.y)
            cubicTo(point(.326f).x, pivot.y, point(.342f).x, point(0f, -.010f).y,
                point(.384f).x, point(0f, -.028f).y)
            cubicTo(point(.446f).x, point(0f, -.055f).y, point(.499f).x, point(0f, -.04f).y,
                point(.553f).x, point(0f, -.02287f).y)
        }
        val underside = Stroke(unit * .0155f, cap = StrokeCap.Round)
        val tube = Stroke(unit * .013f, cap = StrokeCap.Round)
        val silver = Stroke(unit * .010f, cap = StrokeCap.Round)
        val glint = Stroke(unit * .003f, cap = StrokeCap.Round)
        // The 18-degree shell and cantilever place the tip .623 of a platter diameter from the pivot.
        val head = point(.55262f, -.02287f)
        fun part(x: Float, y: Float = 0f) = head + Offset(unit * x, unit * y)
        val socket = Brush.linearGradient(metal, part(0f, -.010f), part(0f, .010f))
        val shadowPosition = point(-.033f, -.025f)
        val base = point(-.031f, -.033f)
        val bracketSize = sizeOf(.068f, .066f)
        val mountRadius = radius(.015f)
        val pin = radius(.003f)
        onDrawBehind {
            val down = contact.value
            val angle = stylusAngle(fraction.value, down)
            val lift = unit * (.004f + .010f * (1f - down))
            // Fixed plinth and the two shoulders of the bearing.
            drawRoundRect(shadow, shadowPosition, bracketSize, mountRadius)
            drawRoundRect(mountingBlock, base, bracketSize, mountRadius)
            drawRoundRect(carbon, point(-.022f, -.024f), sizeOf(.048f, .048f), radius(.007f))
            translate(left = -lift * .38f, top = lift) {
                rotate(angle, pivot) {
                    drawPath(shaft, shadow, style = underside)
                    rotate(18f, head) {
                        drawRoundRect(shadow, part(-.004f, -.016f), sizeOf(.069f, .032f), radius(.005f))
                    }
                }
            }
            rotate(angle, pivot) {
                drawPath(shaft, dark, style = tube)
                drawPath(shaft, Color(0xffaeb5be), style = silver)
                translate(top = unit * .0022f) { drawPath(shaft, Color.White.copy(.95f), style = glint) }
                // Short counterweight, collar and axle. The axle has two exposed silver ends.
                drawRoundRect(dark, point(-.092f, -.022f), sizeOf(.043f, .044f), pin)
                drawRoundRect(cap, point(-.087f, -.024f), sizeOf(.032f, .048f), pin)
                drawRoundRect(barrel, point(.038f, -.012f), sizeOf(.034f, .024f), pin)
                drawRoundRect(hinge, point(-.016f, -.038f), sizeOf(.032f, .076f), radius(.005f))
                drawRoundRect(carbon, point(-.027f, -.024f), sizeOf(.056f, .048f), radius(.008f))
                drawRoundRect(barrel, point(-.034f, -.012f), sizeOf(.076f, .024f), pin)
                drawLine(dark, point(-.008f), point(.009f), unit * .003f, StrokeCap.Round)
                // Low-profile cartridge, finger lift and a gold stylus housing at the leading edge.
                rotate(18f, head) {
                    drawLine(carbon, part(.024f, -.012f), part(.030f, -.034f), unit * .005f, StrokeCap.Round)
                    drawLine(light, part(.024f, -.013f), part(.030f, -.034f), unit * .0026f, StrokeCap.Round)
                    drawRoundRect(socket, part(-.015f, -.010f), sizeOf(.016f, .020f), pin)
                    drawRoundRect(cartridge, part(-.001f, -.016f), sizeOf(.061f, .032f), radius(.005f))
                    drawLine(light.copy(.58f), part(.005f, .014f), part(.054f, .014f), unit * .0014f)
                    drawRoundRect(gold, part(.058f, -.010f), sizeOf(.008f, .020f), radius(.002f))
                    drawLine(light, part(.065f), part(.074f), unit * .003f)
                    drawCircle(Color.White, unit * .0021f, part(.074f))
                    drawCircle(light, unit * .0025f, part(.015f, -.007f))
                    drawCircle(light, unit * .0025f, part(.015f, .007f))
                }
            }
        }
    })
}
