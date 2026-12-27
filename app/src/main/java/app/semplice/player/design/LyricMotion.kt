package app.semplice.player.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import app.semplice.player.playback.mergeLyricExtras
import app.semplice.player.playback.lyricLayerPreferences
import app.semplice.player.playback.PlaybackStatus
import app.semplice.player.playback.VocalLayer
import app.semplice.player.playback.lineEnd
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.data.TextRole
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

internal fun lyricScrollDuration(span: Long, speed: Float): Int {
    val preferred = (340 / speed.coerceIn(.5f, 1.8f)).toInt()
    return if (span <= 0) preferred else minOf(preferred, (span * .64).toInt().coerceAtLeast(60))
}

private val effects = listOf(
    "SMOOTH" to R.string.lyric_smooth, "SPRING" to R.string.lyric_spring,
    "CASCADE" to R.string.lyric_cascade, "FADE" to R.string.lyric_fade,
    "SCALE" to R.string.lyric_scale_fx, "DEPTH" to R.string.lyric_depth,
    "WAVE" to R.string.lyric_wave, "KARAOKE" to R.string.lyric_karaoke,
    "BREAK" to R.string.lyric_break, "LIFT" to R.string.eps_lift,
)

@Composable
internal fun LyricDisplayOptions(model: MainViewModel, effectsOnly: Boolean = false) {
    val visual = LocalStyleSettings.current.visual
    val enabled = visual.lyricEffects
    val t = labels()
    Column(Modifier.fillMaxWidth()) {
        if (!effectsOnly) {
            LyricTranslationSize(model)
            ValueSlider(t("行间距", "Line spacing"), visual.lyricLineSpacing.coerceIn(4, 24), 4..24, " dp",
                { value -> model.editVisual { it.copy(lyricLineSpacing = value) } }, "lyric-line-spacing")
            ValueSlider(t("歌词提前显示", "Lyric lead"), visual.lyricLeadMs.coerceIn(-2000, 2000), -2000..2000, " ms",
                { value -> model.editVisual { it.copy(lyricLeadMs = value) } }, "lyric-lead")
            if (visual.lyricLeadMs != 0) SmallAction({ model.editVisual { it.copy(lyricLeadMs = 0) } }) {
                ScriptText(t("还原显示时间", "Reset timing"))
            }
            AppearanceHeading(stringResource(R.string.lyric_animation))
        }
        val presets = listOf(setOf("SMOOTH", "FADE", "SCALE"), setOf("SPRING", "CASCADE", "FADE", "KARAOKE", "LIFT"), emptySet())
        BubbleTabs(listOf(t("自然", "Natural"), t("律动", "Rhythmic"), t("静止", "Still")), presets.indexOf(enabled)) { index ->
            model.editVisual { it.copy(lyricEffects = presets[index]) }
        }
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
            SmallAction({ model.editVisual { it.copy(lyricEffects = emptySet()) } }) {
                ScriptText(stringResource(R.string.lyric_static))
            }
        }
    }
}

@Composable
internal fun LyricTranslationSize(model: MainViewModel) {
    ValueSlider(stringResource(R.string.lyric_translation_size), LocalStyleSettings.current.visual.translationScale,
        60..100, "%", { size -> model.editVisual { it.copy(translationScale = size) } }, "translation-size")
}

@Composable
internal fun LyricPanel(model: MainViewModel, id: String, title: String, lyrics: LyricSheet,
    position: State<Long>, secondary: Color, accent: Color, pick: () -> Unit, seek: (Long) -> Unit) {
    if (lyrics.lines.isEmpty()) {
        Column(Modifier.fillMaxSize().testTag("player-lyrics-empty"), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            ScriptText(stringResource(R.string.player_no_lyrics), color = secondary, textAlign = TextAlign.Center)
            SmallAction(onClick = pick) { ScriptText(stringResource(R.string.player_pick_lyrics), color = accent) }
        }
        return
    }
    val prefs = LocalContext.current.lyricLayerPreferences()
    val lineState = remember(id, lyrics, prefs) { LyricLineState(id, prefs) }
    val display = rememberLyricLayers(prefs)
    val shown = remember(lyrics, lineState.saved) { mergeLyricExtras(lyrics.lines, lineState.saved) }
    val settings = LocalStyleSettings.current.visual
    val fx = if (miniMarqueeEnabled()) settings.lyricEffects else emptySet()
    val strength = settings.lyricMotionStrength.coerceIn(10, 100) / 100f
    val speed = settings.lyricMotionSpeed.coerceIn(50, 180) / 100f
    val size = MaterialTheme.typography.h6.fontSize * (settings.lyricsScale.coerceIn(70, 180) / 100f)
    val translatedSize = size * (settings.translationScale.coerceIn(60, 100) / 100f)
    val lead = settings.lyricLeadMs.coerceIn(-2000, 2000)
    val clock = remember(position, lead) { derivedStateOf { (position.value + lead).coerceAtLeast(0L) } }
    val active by remember(lyrics, clock) { derivedStateOf { lyrics.activeAt(clock.value) } }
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
    if (lineState.selected >= 0) key(lyrics, lineState.selected) {
        LyricLineActions(model, title, shown, lineState)
    }
    if (lineState.loop >= 0) DisposableEffect(lineState) {
        val entry = model.playback.now.value.song?.entryId
        onDispose {
            // Release the audition marker so normal fades resume after a loop.
            if (PlaybackStatus.audition == entry) PlaybackStatus.audition = null
        }
    }
    LaunchedEffect(lineState.loop, lyrics, id) {
        val loop = lineState.loop
        if (loop < 0) return@LaunchedEffect
        val from = lyrics.lines.getOrNull(loop)?.timeMs
        val entry = model.playback.now.value.song?.entryId
        val until = from?.let { lineEnd(lyrics.lines, loop, model.playback.now.value.durationMs) }
        if (entry == null || from == null || until == null) { lineState.loop = -1; return@LaunchedEffect }
        while (lineState.loop == loop && model.playback.now.value.song?.entryId == entry) {
            delay(60)
            if (lineState.loop != loop || model.playback.now.value.song?.entryId != entry) break
            if (!model.playback.now.value.showPause) continue
            val at = model.playback.positionMs()
            if (at < from - 400 || at > until + 500) { lineState.loop = -1; break }
            if (at >= until - minOf(75L,(until-from)/5)) { seek(from); delay(120) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxHeight
        val padded = remember(lyrics) { lyrics.lines.any { it.timeMs != null } }
        val inset = if (padded) viewport / 2 else 14.dp
        val side = if (padded && (lyrics.lines.lastOrNull()?.timeMs ?: 0) >= 3600000) 60.dp else 48.dp
        LaunchedEffect(active, lyrics, display, shown, manual, dragging, viewport, size, translatedSize,
            settings.lyricLineSpacing, settings.typeOverrides, fx, speed) {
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
            val span = (lyrics.lines.getOrNull(index + 1)?.timeMs ?: 0L) - (lyrics.lines[index].timeMs ?: 0L)
            val duration = lyricScrollDuration(span, speed)
            when {
                distant -> list.scrollBy(offset)
                duration < 180 && ("SPRING" in fx || "SMOOTH" in fx) -> list.animateScrollBy(offset, tween(duration))
                "SPRING" in fx -> list.animateScrollBy(offset, spring(
                    dampingRatio = .98f - strength * .32f, stiffness = Spring.StiffnessLow * speed))
                "SMOOTH" in fx -> list.animateScrollBy(offset, tween(duration))
                else -> list.scrollBy(offset)
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("player-lyrics-lines"), state = list,
            contentPadding = PaddingValues(top = inset, bottom = inset,
                start = if (padded || maxWidth > 300.dp) side else 4.dp, end = 42.dp)) {
            itemsIndexed(shown, key = { index, _ -> index }) { index, line ->
                val focused = index == active || (line.vocals?.singer != null && active > index &&
                    (line.endMs ?: 0) > (shown.getOrNull(active)?.timeMs ?: 0) && clock.value < (line.endMs ?: 0))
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
                Column(Modifier.fillMaxWidth().combinedClickable(
                    onClick = { if (line.timeMs == null) lineState.selected=index else { lineState.loop=-1; jump(line.timeMs) } },
                    onLongClick = { lineState.selected=index })
                    .graphicsLayer {
                        this.alpha = alpha.value
                        scaleX = scale.value
                        scaleY = scale.value
                        translationY = ripple.value.dp.toPx()
                    }.then(depth).padding(horizontal = 8.dp, vertical = settings.lyricLineSpacing.coerceIn(4,24).dp).testTag("lyric-line-$index"),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val ink = if (focused) accent else secondary
                    val weight = if (focused) FontWeight.SemiBold else FontWeight.Medium
                    val vocals = line.vocals
                    val auxSize = size * (display.percent / 100f)
                    val kana = vocals?.kana?.takeIf { display.kana }
                    val roman = vocals?.roman?.takeIf { display.roman }
                    val translation = line.translation?.takeIf { display.translated }
                    val showLead = display.lead || (kana == null && roman == null && translation == null)
                    @Composable fun lane(item: VocalLayer, font: TextUnit, tint: Color = ink) {
                        if (focused && "KARAOKE" in fx && item.words.isNotEmpty())
                            KaraokeLine(LyricLine(item.timeMs,item.text,words=item.words,endMs=item.endMs),
                                clock,font,accent,secondary,weight,0f)
                        else ScriptText(item.text, color=tint, fontWeight=weight, fontSize=font, textAlign=TextAlign.Center)
                    }
                    @Composable fun phonetic(item: VocalLayer) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalLyricRole provides TextRole.PRONUNCIATION) {
                            lane(item, auxSize)
                        }
                    }
                    if (kana != null) phonetic(kana)
                    if (showLead) {
                        if (focused && "KARAOKE" in fx && line.words.isNotEmpty())
                            KaraokeLine(line,clock,size,accent,secondary,weight,if ("LIFT" in fx) strength else 0f)
                        else ScriptText(line.text, color = ink, fontWeight = weight, fontSize = size,
                            style = MaterialTheme.typography.h6, textAlign = TextAlign.Center)
                    }
                    if (roman != null) phonetic(roman)
                    if (translation != null) androidx.compose.runtime.CompositionLocalProvider(LocalLyricRole provides TextRole.TRANSLATION) {
                        val translated = vocals?.translated
                        if (translated != null && translated.text == translation) lane(translated,translatedSize)
                        else ScriptText(translation, Modifier.padding(top = 4.dp), color = ink, fontWeight = weight,
                            fontSize = translatedSize, textAlign = TextAlign.Center)
                    }
                    if (display.back && vocals?.backing != null) {
                        Column(Modifier.fillMaxWidth().padding(top=5.dp), horizontalAlignment=Alignment.End) {
                            lane(vocals.backing,translatedSize,ink.copy(alpha=.8f))
                            if (display.roman) vocals.backingRoman?.let { phonetic(it) }
                            if (display.translated) vocals.backingTranslation?.let {
                                androidx.compose.runtime.CompositionLocalProvider(LocalLyricRole provides TextRole.TRANSLATION) {
                                    lane(it, translatedSize)
                                }
                            }
                        }
                    }
                    if (focused && "BREAK" in fx) {
                        val end = line.endMs ?: line.words.lastOrNull()?.endMs
                        val next = lyrics.lines.getOrNull(index + 1)?.timeMs
                        if (end != null && next != null && next - end >= 3000) BreakDots(clock, end, next, accent)
                    }
                }
            }
        }
        preview?.let { time ->
            Column(Modifier.align(Alignment.CenterStart).width(side).heightIn(min = 48.dp)
                .clickable { lineState.loop = -1; jump(time) }.testTag("lyric-preview"),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                ScriptText(formatTime(time), color = accent, fontSize = 11.sp, maxLines = 1)
                Canvas(Modifier.fillMaxWidth().padding(start = 5.dp).height(4.dp)) {
                    drawLine(accent.copy(alpha = .75f), Offset.Zero, Offset(this.size.width, 0f), 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                }
            }
        }
        if (lineState.loop >= 0) GlyphButton(Glyph.RepeatOne, stringResource(R.string.eps_unloop),
            { lineState.loop = -1 }, Modifier.align(Alignment.TopEnd).padding(top = 102.dp)
                .testTag("lyric-stop-loop"), tint = accent)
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
    secondary: Color, weight: FontWeight, lift: Float) {
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val clock = remember(line, position) { Animatable(position.value.toFloat()) }
    LaunchedEffect(line, position) {
        snapshotFlow { position.value }.collectLatest { time ->
            val target = time.toFloat()
            if (target < clock.value || target - clock.value > 500f) clock.snapTo(target)
            else clock.animateTo(target, tween(88, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    // Two glyph passes share a single measured layout. The active word is excluded from
    // the static pass, so its rising edge never leaves a second shadow underneath.
    ScriptText(line.text, Modifier.graphicsLayer {
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
    }.drawWithContent {
        val metrics = layout
        val time = clock.value.toLong()
        val word = line.words.lastOrNull { it.startMs <= time }
        if (word == null || metrics == null || word.end > line.text.length) {
            drawContent()
            return@drawWithContent
        }
        val until = word.endMs
        val ratio = if (until == null || until <= word.startMs) 1f else
            ((time - word.startMs).toFloat() / (until - word.startMs)).coerceIn(0f, 1f)
        val path = metrics.getPathForRange(word.start, word.end)
        val rise = -sin(ratio * Math.PI).toFloat() * lift * 2.5.dp.toPx()
        clipPath(path, ClipOp.Difference) {
            this@drawWithContent.drawContent()
            if (word.start > 0) drawPath(metrics.getPathForRange(0,word.start),accent,blendMode=BlendMode.SrcIn)
        }
        translate(top = rise) {
            clipPath(path) {
                this@drawWithContent.drawContent()
                val bounds = path.getBounds()
                val width = bounds.width.coerceAtLeast(1f)
                val x = bounds.left + width * ratio
                if (ratio == 1f) drawPath(path,accent,blendMode=BlendMode.SrcIn)
                else drawPath(path,Brush.horizontalGradient(listOf(accent,secondary),
                    startX=x - width*.09f,endX=x + width*.09f),blendMode=BlendMode.SrcIn)
            }
        }
    }, color=secondary,fontSize=size,fontWeight=weight,textAlign=TextAlign.Center,
        style=MaterialTheme.typography.h6,onTextLayout={layout=it})
}
