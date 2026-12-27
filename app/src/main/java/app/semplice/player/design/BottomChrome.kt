// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package app.semplice.player.design

// Adapted from Melox's Apache-2.0 LiquidGlassNavigationBar and InteractiveHighlight,
// which credit Kyant0/AndroidLiquidGlass. Semplice uses public Backdrop APIs,
// keeps high-contrast labels sharp, and has a four-destination local nav bar.

import androidx.annotation.StringRes
import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.zIndex
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.NowPlaying
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Surface as MiuixSurface

internal enum class Tab(@StringRes val title: Int, val glyph: Glyph) {
    Songs(R.string.category_songs, Glyph.Music),
    Library(R.string.nav_library, Glyph.Library),
    Search(R.string.discover, Glyph.Discover),
    Settings(R.string.settings, Glyph.Settings),
}

@Composable
internal fun BottomChrome(
    activeTab: Tab,
    now: NowPlaying,
    backdrop: Backdrop?,
    model: MainViewModel,
    pagePosition: () -> Float, animate: Boolean,
    onTab: (Tab, Boolean) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visualEffects = LocalStyleSettings.current.visual
    val gravity = rememberGlassGravity(backdrop != null && animate && visualEffects.glassGravity && !visualEffects.efficientGlass)
    Column(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)
            .widthIn(max = 544.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val song = now.song
        val track = if (song != null && !song.id.startsWith("plugin:")) remember(song.id) { model.library.observeTrack(song.id) }
            .collectAsStateWithLifecycle(initialValue = null).value?.takeIf { it.id == song.id } else null
        val artwork = if (song != null) playerArtwork(model, song, track, 128) else null
        val accent = artworkAccent(artwork, MaterialTheme.colors.isLight)
        androidx.compose.runtime.CompositionLocalProvider(LocalDecorativeAccent provides accent) {
        if (song != null) {
            val locate = LocalLocateSong.current
            val visual = LocalStyleSettings.current.visual
            val height = visual.miniHeight.coerceIn(56, 88).dp
            val type = MaterialTheme.typography
            val showArtist = with(androidx.compose.ui.platform.LocalDensity.current) {
                type.subtitle1.lineHeight.toDp() + type.caption.lineHeight.toDp() + 8.dp <= height
            }
            val position = playerClock(model.playback, now)
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val miniWidth = (maxWidth * (visual.miniWidth.coerceIn(70, 100) / 100f)).coerceIn(minOf(maxWidth, 292.dp), maxWidth)
                MiniPlayerFrame(backdrop, gravity, { playbackFraction(position.value, now.durationMs) }, Modifier.width(miniWidth).testTag("mini-player")) {
                    Row(
                        Modifier.fillMaxWidth().height(height).padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp)
                                .then(if (track != null && LocalStyleSettings.current.longPress) Modifier.combinedClickable(onClickLabel = stringResource(R.string.open_player),
                                    onLongClickLabel = stringResource(R.string.locate_song), onLongClick = { locate(song.id) }, onClick = onOpenPlayer)
                                    else Modifier.clickable(onClickLabel = stringResource(R.string.open_player), onClick = onOpenPlayer))
                                .testTag("open-full-player").padding(start = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverImage(artwork, Modifier.size(40.dp).clip(artworkShape()))
                            Column(Modifier.weight(1f).padding(start = 6.dp, end = 2.dp, top = 3.dp, bottom = 3.dp)) {
                                val moving = visual.pageMotion && miniMarqueeEnabled()
                                key(song.entryId) {
                                    Text(songTitle(song.id, song.title).ifBlank { stringResource(R.string.unknown_title) },
                                        modifier = if (moving) Modifier.fillMaxWidth().basicMarquee(
                                            iterations = Int.MAX_VALUE, initialDelayMillis = 2600, repeatDelayMillis = 4300,
                                            velocity = 30.dp) else Modifier.fillMaxWidth(),
                                        style = MaterialTheme.typography.subtitle1, maxLines = 1,
                                        overflow = if (moving) TextOverflow.Clip else TextOverflow.Ellipsis)
                                }
                                if (showArtist) Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) },
                                    style = MaterialTheme.typography.caption, color = MaterialTheme.colors.onSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        val buttonsWidth = (miniWidth * (visual.miniControls.coerceIn(40, 72) / 100f))
                            .coerceIn(minOf(miniWidth - 72.dp, 192.dp), miniWidth - 72.dp)
                        Row(Modifier.width(buttonsWidth), horizontalArrangement = Arrangement.SpaceEvenly) {
                        GlyphButton(Glyph.Previous, stringResource(R.string.previous), model.playback::previous,
                            Modifier.testTag("mini-previous"))
                        GlyphButton(if (now.showPause) Glyph.Pause else Glyph.Play,
                            stringResource(if (now.showPause) R.string.pause else R.string.play), model.playback::toggle)
                        GlyphButton(Glyph.Next, stringResource(R.string.next), model.playback::next, enabled = now.hasNext)
                        GlyphButton(Glyph.Queue, stringResource(R.string.queue), onOpenQueue, Modifier.testTag("mini-queue"))
                        }
                    }
                }
            }
        }
        LiquidTabBar(activeTab, backdrop, gravity, pagePosition, animate, onTab)
        }
    }
}

@Composable
private fun LiquidTabBar(selected: Tab, pageBackdrop: Backdrop?, gravity: androidx.compose.runtime.State<Offset>, pagePosition: () -> Float, animate: Boolean, onTab: (Tab, Boolean) -> Unit) {
    val direction = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    val latestPosition = rememberUpdatedState(pagePosition)
    val style = LocalStyleSettings.current.visual
    val motion = remember(scope, animate, style.rebound) {
        DampedNavPill(scope, { latestPosition.value() }, animate, style.rebound.coerceIn(0, 100))
    }
    DisposableEffect(motion) { onDispose { motion.dispose() } }
    val host = androidx.compose.ui.platform.LocalView.current
    val tick = rememberUpdatedState<() -> Unit> {
        if (style.tabHaptics) host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }
    val latestCallback = rememberUpdatedState<(Tab) -> Unit> {
        if (it != selected || abs(pagePosition() - it.ordinal) > .001f) onTab(it, false)
    }
    val visualTab by remember(motion) {
        derivedStateOf { Tab.entries[pillDestination(motion.value, Tab.entries.size)] }
    }

    val glass = pageBackdrop != null
    val colors = MaterialTheme.colors
    val bubble = if (style.artworkPalette) LocalDecorativeAccent.current else style.pillColor?.let(::Color)
    val dark = !colors.isLight
    val shape = RoundedCornerShape(percent = 50)
    val decorative = LocalDecorativeAccent.current
    val exportedBar = if (glass) rememberLayerBackdrop() else null
    // An independent tab layer gives the lens real icons and text to refract.
    // Never record the lens into its own input or paint duplicate focus targets.
    val tabsBackdrop = if (glass && !style.efficientGlass) rememberLayerBackdrop() else null
    val pillBackdrop = if (pageBackdrop != null && exportedBar != null) {
        if (tabsBackdrop == null) rememberCombinedBackdrop(pageBackdrop, exportedBar)
        else rememberCombinedBackdrop(pageBackdrop, exportedBar, tabsBackdrop)
    } else null
    val body = if (pageBackdrop != null) Modifier.drawBackdrop(
        backdrop = pageBackdrop,
        shape = { shape },
        effects = {
            padding = 40.dp.toPx()
            if (!style.efficientGlass) sceneBloom(.31f)
            vibrancy()
            blur(4.dp.toPx())
            lens(24.dp.toPx(), 24.dp.toPx(), depthEffect = true, chromaticAberration = style.dispersion > 0 && !style.efficientGlass)
        },
        highlight = { Highlight.Default.copy(alpha = .75f) },
        exportedBackdrop = exportedBar,
        onDrawSurface = {
            drawRect(if (dark) Color(0xff1c1c21).copy(alpha = .43f) else Color(0xfff8f8fa).copy(alpha = .45f))
            val rim = .35.dp.toPx().coerceAtLeast(1f)
            drawRoundRect(Color.White.copy(alpha = if (dark) .19f else .62f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2 * rim))
            val pressure = motion.pressProgress
            val point = motion.contactPoint
            if (point != null && pressure > .001f) {
                // Melox's press spot, rendered with a public Compose gradient.
                val spot = Color.White.copy(alpha = .12f * pressure)
                val center = Offset(size.width * point.x.coerceIn(0f, 1f), size.height * point.y.coerceIn(0f, 1f))
                drawRect(Color.White, alpha = .06f * pressure, blendMode = BlendMode.Plus)
                drawRect(Brush.radialGradient(0f to spot, .5f to spot, 1f to Color.Transparent,
                    center = center, radius = size.minDimension * 1.2f), blendMode = BlendMode.Plus)
            }
        },
    ) else Modifier.glassMaterial(shape, LocalStyleSettings.current.material, 1f, LocalPageLayers.current)

    Box(Modifier.fillMaxWidth().testTag(if (glass) "glass-bottom" else if (LocalPageLayers.current.hasFrost) "frosted-bottom" else "solid-bottom")) {
        Box(Modifier.matchParentSize()
            .graphicsLayer {
                translationX = motion.panelOffset * 4.dp.toPx()
                val scale = 1f + 12.dp.toPx() * motion.pressProgress / size.width.coerceAtLeast(1f)
                scaleX = scale
                scaleY = scale
            }.then(body))
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(4.dp)
                .dragLiquidPill(motion, direction, latestCallback, tick)
                .testTag("bottom-tab-strip"),
        ) {
            val segment = maxWidth / Tab.entries.size
            Box(Modifier.matchParentSize().zIndex(if (tabsBackdrop != null) 1f else 0f)) {
                val lensMaterial = if (pillBackdrop != null) Modifier.drawBackdrop(
                    backdrop = pillBackdrop,
                    shape = { shape },
                    effects = {
                        val pressure = motion.pressProgress
                        padding = maxOf(padding, 18.dp.toPx())
                        val curvature = .22f + .78f * pressure
                        if (!style.efficientGlass) lens((10.dp * curvature).toPx(), (14.dp * curvature).toPx(),
                            depthEffect = true, chromaticAberration = style.dispersion > 0)
                        if (!style.efficientGlass) {
                            val down = gravity.value * (style.gravityPower.coerceIn(0, 100) / 60f)
                            val speed = motion.impulse * if (direction == LayoutDirection.Ltr) 1f else -1f
                            prismaticRim(down + Offset(motion.panelOffset + speed * .52f, 0f),
                                style.dispersion / 70f * (.65f + .4f * pressure + .45f * kotlin.math.abs(motion.impulse)))
                        }
                    },
                    highlight = { Highlight.Default.copy(alpha = .28f + .72f * motion.pressProgress) },
                    shadow = null,
                    innerShadow = {
                        val pressure = motion.pressProgress
                        if (pressure > 0.001f) InnerShadow(radius = 8.dp * pressure,
                            offset = DpOffset.Zero, alpha = pressure * .62f) else null
                    },
                    layerBlock = { scaleX = motion.stretchX; scaleY = motion.stretchY(size.height, size.width * Tab.entries.size + 8.dp.toPx(), 1.dp.toPx()) },
                    onDrawSurface = {
                        val pressure = motion.pressProgress
                        drawRect(bubble ?: if (dark) Color.White else Color.Black,
                            alpha = if (bubble == null) .105f - .045f * pressure else .21f + .05f * pressure)
                        if (!style.efficientGlass) {
                            val g = gravity.value
                            // A narrow meniscus stretches toward the next segment as the lens crosses its border.
                            val drift = (motion.value - kotlin.math.round(motion.value)) * 2f
                            if (kotlin.math.abs(drift) > .01f) {
                                val side = if (direction == LayoutDirection.Ltr) drift else -drift
                                val centre = center + Offset(side * size.width * .5f, 0f)
                                val bridge = (bubble ?: decorative).copy(alpha = .14f * kotlin.math.abs(drift))
                                drawRect(Brush.radialGradient(listOf(bridge, Color.Transparent), centre,
                                    radius = (size.height * .86f).coerceAtLeast(1f)))
                            }
                            val light = Offset(.52f + g.x * .42f, .72f + g.y * .42f) * size.minDimension
                            drawRoundRect(Brush.linearGradient(
                                listOf(Color.White.copy(alpha = .39f + .34f * pressure), Color.Transparent,
                                    Color.White.copy(alpha = .16f + .18f * pressure)),
                                center - light, center + light),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.45.dp.toPx()))
                        }
                    },
                ) else Modifier.graphicsLayer {
                    scaleX = motion.stretchX
                    scaleY = motion.stretchY(size.height, size.width * Tab.entries.size + 8.dp.toPx(), 1.dp.toPx())
                }.background((bubble ?: colors.onSurface).copy(alpha = if (bubble != null) .32f else if (dark) .18f else .1f), shape)
                Box(
                    Modifier.offset {
                        val band = motion.panelOffset * 4.dp.toPx() * if (direction == LayoutDirection.Ltr) 1f else -1f
                        IntOffset((segment.toPx() * motion.value + band).roundToInt(), 0)
                    }.width(segment).fillMaxHeight().testTag("navigation-pill").then(lensMaterial),
                )
            }
            val recordTabs = if (tabsBackdrop == null) Modifier else Modifier.layerBackdrop(tabsBackdrop)
            Row(Modifier.fillMaxWidth().selectableGroup().then(recordTabs), verticalAlignment = Alignment.CenterVertically) {
                Tab.entries.forEach { tab ->
                    val isSelected = tab == selected
                    val tabInk = if (tab == visualTab) decorative else colors.onSurface
                    Column(
                        Modifier.weight(1f).heightIn(min = 56.dp).clip(shape)
                            .selectable(selected = isSelected, onClick = { motion.followPage(); onTab(tab, true) }, role = Role.Tab)
                            .testTag("tab-" + tab.name)
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(Modifier.graphicsLayer {
                            val proximity = (1f - abs(motion.value - tab.ordinal)).coerceIn(0f, 1f)
                            val scale = 1f + .2f * motion.pressProgress * proximity
                            scaleX = scale
                            scaleY = scale
                        }) {
                            GlyphIcon(tab.glyph, tint = tabInk, size = 21.dp)
                        }
                        Text(stringResource(tab.title), style = MaterialTheme.typography.caption,
                            color = tabInk,
                            fontWeight = if (tab == visualTab) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

internal fun playbackFraction(position: Long, duration: Long): Float =
    if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f

@Composable
private fun MiniPlayerFrame(backdrop: Backdrop?, gravity: androidx.compose.runtime.State<Offset>, progress: () -> Float, modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(34.dp)
    val colors = MaterialTheme.colors
    val base = colors.surface
    val tint = base.copy(alpha = if (colors.isLight) .56f else .66f)
    val style = LocalStyleSettings.current.visual
    val edge = if (style.artworkPalette) LocalDecorativeAccent.current.copy(alpha = .40f)
        else if (colors.isLight) Color.Black.copy(alpha = .12f) else Color.White.copy(alpha = .16f)
    val material = if (backdrop == null) Modifier.glassMaterial(shape, LocalStyleSettings.current.material, 1f, LocalPageLayers.current) else Modifier.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            if (!style.efficientGlass) sceneBloom()
            vibrancy(); blur(4.dp.toPx()); lens(20.dp.toPx(), 24.dp.toPx())
            if (!style.efficientGlass) prismaticRim(gravity.value * (style.gravityPower.coerceIn(0,100) / 60f), style.dispersion / 85f)
        },
        onDrawSurface = { drawRect(tint) },
    )
    val fill = LocalDecorativeAccent.current.copy(alpha = if (colors.isLight) .24f else .30f)
    MiuixSurface(
        modifier = modifier.then(material),
        shape = shape,
        color = Color.Transparent,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, edge),
        shadowElevation = if (backdrop != null) 0.dp else 3.dp,
    ) {
        Box(Modifier.fillMaxWidth().clip(shape).graphicsLayer().drawBehind {
            drawRect(fill, size = androidx.compose.ui.geometry.Size(size.width * progress(), size.height))
        }) { content() }
    }
}

@Composable
internal fun miniMarqueeEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val enabled = remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled.value = ValueAnimator.areAnimatorsEnabled() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled.value
}
