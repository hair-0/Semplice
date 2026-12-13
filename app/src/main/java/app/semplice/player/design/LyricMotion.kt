package app.semplice.player.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.IconButton
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.unit.sp
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

internal val LocalLyricPreview = compositionLocalOf<(Long?) -> Unit> { {} }

private val effects = listOf(
    "SMOOTH" to R.string.lyric_smooth, "SPRING" to R.string.lyric_spring,
    "CASCADE" to R.string.lyric_cascade, "FADE" to R.string.lyric_fade,
    "SCALE" to R.string.lyric_scale_fx, "DEPTH" to R.string.lyric_depth,
    "WAVE" to R.string.lyric_wave, "KARAOKE" to R.string.lyric_karaoke,
    "BREAK" to R.string.lyric_break,
)

@Composable
internal fun LyricDisplayOptions(model: MainViewModel) {
    val visual = LocalStyleSettings.current.visual
    val enabled = visual.lyricEffects
    Column(Modifier.fillMaxWidth()) {
        ValueSlider(stringResource(R.string.lyric_translation_size), visual.translationScale, 60..100, "%",
            { size -> model.editVisual { it.copy(translationScale = size) } }, "translation-size")
        AppearanceHeading(stringResource(R.string.lyric_animation))
        effects.forEach { (name, label) ->
            if (name != "DEPTH" || android.os.Build.VERSION.SDK_INT >= 31)
                SwitchRow(stringResource(label), null, name in enabled, true, "lyric-effect-$name") { checked ->
                    model.editVisual { style ->
                        val other = when (name) { "SPRING" -> "SMOOTH"; "SMOOTH" -> "SPRING"; else -> "" }
                        style.copy(lyricEffects = if (checked) style.lyricEffects - other + name else style.lyricEffects - name)
                    }
                }
        }
        if (enabled.isNotEmpty()) {
            ValueSlider(stringResource(R.string.lyric_strength), visual.lyricMotionStrength, 10..100, "%",
                { strength -> model.editVisual { it.copy(lyricMotionStrength = strength) } }, "lyric-strength")
            ValueSlider(stringResource(R.string.lyric_speed), visual.lyricMotionSpeed, 50..180, "%",
                { speed -> model.editVisual { it.copy(lyricMotionSpeed = speed) } }, "lyric-speed")
            TextButton({ model.editVisual { it.copy(lyricEffects = emptySet()) } }) {
                ScriptText(stringResource(R.string.lyric_static))
            }
        }
    }
}

@Composable
internal fun LyricPanel(model: MainViewModel, id: String, title: String, lyrics: LyricSheet,
    position: State<Long>, secondary: Color, accent: Color, pick: () -> Unit, seek: (Long) -> Unit) {
    if (lyrics.lines.isEmpty()) {
        Column(Modifier.fillMaxSize().testTag("player-lyrics-empty"), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            ScriptText(stringResource(R.string.player_no_lyrics), color = secondary, textAlign = TextAlign.Center)
            TextButton(onClick = pick) { ScriptText(stringResource(R.string.player_pick_lyrics), color = accent) }
        }
        return
    }
    val settings = LocalStyleSettings.current.visual
    val fx = if (miniMarqueeEnabled()) settings.lyricEffects else emptySet()
    val strength = settings.lyricMotionStrength.coerceIn(10, 100) / 100f
    val speed = settings.lyricMotionSpeed.coerceIn(50, 180) / 100f
    val size = MaterialTheme.typography.h6.fontSize * (settings.lyricsScale.coerceIn(70, 180) / 100f)
    val translatedSize = size * (settings.translationScale.coerceIn(60, 100) / 100f)
    val active by remember(lyrics, position) { derivedStateOf { lyrics.activeAt(position.value) } }
    val list = rememberLazyListState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var manual by remember(id) { mutableStateOf(false) }
    val onPreview by rememberUpdatedState(LocalLyricPreview.current)
    LaunchedEffect(dragging, list.isScrollInProgress, id) {
        if (dragging) manual = true
        else if (manual && !list.isScrollInProgress) { delay(3000); manual = false }
    }
    // Choose the closest timed row by its measured centre, including the translated line.
    val preview by remember(list, lyrics, id) {
        derivedStateOf {
            if (!manual) null else {
                val info = list.layoutInfo
                val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                info.visibleItemsInfo.filter { lyrics.lines.getOrNull(it.index)?.timeMs != null }
                    .minByOrNull { abs(it.offset + it.size / 2f - centre) }
                    ?.let { lyrics.lines[it.index].timeMs }
            }
        }
    }
    LaunchedEffect(preview, id) { onPreview(preview) }
    DisposableEffect(id) { onDispose { onPreview(null) } }
    fun jump(time: Long) {
        manual = false
        onPreview(null)
        seek(time)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxHeight
        val padded = remember(lyrics) { lyrics.lines.any { it.timeMs != null } }
        val inset = if (padded) viewport / 2 else 14.dp
        val side = if (padded && (lyrics.lines.lastOrNull()?.timeMs ?: 0) >= 3600000) 60.dp else 48.dp
        LaunchedEffect(active, lyrics, manual, dragging, viewport, size, translatedSize) {
            if (active < 0 || manual || dragging) return@LaunchedEffect
            val index = active
            val distant = list.layoutInfo.visibleItemsInfo.none { it.index == index }
            if (distant) list.scrollToItem(index)
            val offset = snapshotFlow {
                val layout = list.layoutInfo
                layout.visibleItemsInfo.find { it.index == index }?.let {
                    it.offset + it.size / 2f - (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
                }
            }.filterNotNull().first()
            when {
                distant -> list.scrollBy(offset)
                "SPRING" in fx -> list.animateScrollBy(offset, spring(
                    dampingRatio = .98f - strength * .32f, stiffness = Spring.StiffnessLow * speed))
                "SMOOTH" in fx -> list.animateScrollBy(offset, tween((340 / speed).toInt()))
                else -> list.scrollBy(offset)
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("player-lyrics-lines"), state = list,
            contentPadding = PaddingValues(top = inset, bottom = inset,
                start = if (padded || maxWidth > 300.dp) side else 4.dp, end = 42.dp)) {
            itemsIndexed(lyrics.lines, key = { index, _ -> index }) { index, line ->
                val focused = index == active
                val distance = if (active < 0 || manual) 0 else abs(index - active)
                val fade = if ("FADE" in fx) 1f - strength * (.18f * distance).coerceAtMost(.68f) else 1f
                val alpha = animateFloatAsState(fade, tween((260 / speed).toInt()), label = "lyric-fade")
                val scale = animateFloatAsState(if (focused && "SCALE" in fx) 1 + .12f * strength else 1f,
                    tween((240 / speed).toInt()), label = "lyric-focus")
                val ripple = remember { Animatable(0f) }
                LaunchedEffect(active, fx, manual) {
                    ripple.snapTo(0f)
                    if (manual || active < 0 || distance > 5 || ("CASCADE" !in fx && "WAVE" !in fx)) return@LaunchedEffect
                    if ("CASCADE" in fx) ripple.snapTo(strength * distance * 4f)
                    delay((distance * 36 / speed).toLong())
                    if ("WAVE" in fx) ripple.animateTo(-7f * strength, tween((120 / speed).toInt()))
                    ripple.animateTo(0f, tween((240 / speed).toInt()))
                }
                val depth = if ("DEPTH" in fx && distance > 1 && android.os.Build.VERSION.SDK_INT >= 31)
                    Modifier.blur((distance.coerceAtMost(4) * .55f * strength).dp) else Modifier
                Column(Modifier.fillMaxWidth().then(if (line.timeMs != null) Modifier.clickable { jump(line.timeMs) } else Modifier)
                    .graphicsLayer {
                        this.alpha = alpha.value
                        scaleX = scale.value
                        scaleY = scale.value
                        translationY = ripple.value.dp.toPx()
                    }.then(depth).padding(horizontal = 8.dp, vertical = 10.dp).testTag("lyric-line-$index"),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val ink = if (focused) accent else secondary
                    val weight = if (focused) FontWeight.SemiBold else FontWeight.Medium
                    if (focused && "KARAOKE" in fx && line.words.isNotEmpty()) {
                        KaraokeLine(line, position, size, accent, secondary, weight)
                    } else ScriptText(line.text, color = ink, fontWeight = weight, fontSize = size,
                        style = MaterialTheme.typography.h6, textAlign = TextAlign.Center)
                    line.translation?.let { translation ->
                        ScriptText(translation, Modifier.padding(top = 4.dp), color = ink, fontWeight = weight,
                            fontSize = translatedSize, textAlign = TextAlign.Center)
                    }
                    if (focused && "BREAK" in fx) {
                        val end = line.endMs ?: line.words.lastOrNull()?.endMs
                        val next = lyrics.lines.getOrNull(index + 1)?.timeMs
                        if (end != null && next != null && next - end >= 3000) BreakDots(position, end, next, accent)
                    }
                }
            }
        }
        preview?.let { time ->
            Column(Modifier.align(Alignment.CenterStart).width(side).heightIn(min = 48.dp)
                .clickable { jump(time) }.testTag("lyric-preview"),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                ScriptText(formatTime(time), color = accent, fontSize = 11.sp, maxLines = 1)
                Canvas(Modifier.fillMaxWidth().padding(start = 5.dp).height(4.dp)) {
                    drawLine(accent.copy(alpha = .75f), Offset.Zero, Offset(this.size.width, 0f), 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                }
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(top = 2.dp).testTag("lyric-zoom")) {
            // Only the visible pill is narrow. Both controls retain a full 48 dp touch target.
            Box(Modifier.align(Alignment.Center).size(30.dp, 88.dp)
                .background(secondary.copy(alpha = .12f), CircleShape))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                fun resize(delta: Int) = model.editVisual { it.copy(lyricsScale = (it.lyricsScale + delta).coerceIn(70, 180)) }
                IconButton({ resize(10) }, modifier = Modifier.size(48.dp), enabled = settings.lyricsScale < 180) {
                    GlyphIcon(Glyph.Plus, stringResource(R.string.zoom_in),
                        if (settings.lyricsScale < 180) secondary else secondary.copy(alpha = .35f), size = 18.dp)
                }
                Divider(Modifier.width(18.dp), color = secondary.copy(alpha = .2f))
                IconButton({ resize(-10) }, modifier = Modifier.size(48.dp), enabled = settings.lyricsScale > 70) {
                    GlyphIcon(Glyph.Minus, stringResource(R.string.zoom_out),
                        if (settings.lyricsScale > 70) secondary else secondary.copy(alpha = .35f), size = 18.dp)
                }
            }
        }
    }
}

@Composable
private fun BreakDots(position: State<Long>, start: Long, end: Long, tint: Color) {
    Canvas(Modifier.size(48.dp, 14.dp)) {
        val time = position.value
        if (time !in start until end) return@Canvas
        repeat(3) { i ->
            val glow = .58f + .4f * sin((time - start) / 260f - i)
            drawCircle(tint, 3.dp.toPx(), Offset(size.width * (.25f + i * .25f), size.height / 2), glow)
        }
    }
}

@Composable
private fun KaraokeLine(line: LyricLine, position: State<Long>, size: TextUnit, accent: Color,
    secondary: Color, weight: FontWeight) {
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val clock = remember(line, position) { Animatable(position.value.toFloat()) }
    LaunchedEffect(line, position) {
        snapshotFlow { position.value }.collectLatest { time ->
            val target = time.toFloat()
            if (target < clock.value || target - clock.value > 500f) clock.snapTo(target)
            else clock.animateTo(target, tween(88, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    Box {
        ScriptText(line.text, color = secondary, fontSize = size, fontWeight = weight, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.h6, onTextLayout = { layout = it })
        ScriptText(line.text, Modifier.clearAndSetSemantics { }.drawWithContent {
            val metrics = layout ?: return@drawWithContent
            val time = clock.value.toLong()
            val word = line.words.lastOrNull { it.startMs <= time } ?: return@drawWithContent
            val until = word.endMs
            val ratio = if (until == null || until <= word.startMs) 1f else
                ((time - word.startMs).toFloat() / (until - word.startMs)).coerceIn(0f, 1f)
            val progress = word.start + (word.end - word.start) * ratio
            val filled = progress.toInt().coerceIn(0, line.text.length)
            if (filled > 0) clipPath(metrics.getPathForRange(0, filled)) { this@drawWithContent.drawContent() }
            if (filled < word.end && progress > filled) {
                val glyph = metrics.getBoundingBox(filled)
                clipRect(glyph.left, glyph.top, glyph.left + glyph.width * (progress - filled), glyph.bottom) {
                    this@drawWithContent.drawContent()
                }
            }
        }, color = accent, fontSize = size, fontWeight = weight, textAlign = TextAlign.Center, style = MaterialTheme.typography.h6)
    }
}
