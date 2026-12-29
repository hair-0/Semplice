package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*

@Composable
internal fun PresetSample(model: MainViewModel, style: ThemeAppearance, dark: Boolean, modifier: Modifier, small: Boolean) {
    PageSample(model, style, StylePage.SONGS, if (dark) ThemePack.DARK else ThemePack.LIGHT,
        modifier.height(if (small) 126.dp else 232.dp), small)
}

@Composable
internal fun PageSample(model: MainViewModel, style: ThemeAppearance, page: StylePage, pack: ThemePack,
    modifier: Modifier, small: Boolean) = PageSample(model.themeImages, style, page, pack, modifier, small)

// All preview surfaces share the same resolver as the actual pages. Never read playback,
// the library or plugin data, and never start a movie or an animated image in a tile.
@Composable
internal fun PageSample(images: ThemeImages, style: ThemeAppearance, page: StylePage, pack: ThemePack,
    modifier: Modifier, small: Boolean, live: Boolean = false, fullSize: Boolean = false) {
    val dark = pack == ThemePack.DARK
    val settings = remember(style, dark) {
        AppSettings(glass = style.glass, theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
            accent = style.accent, lightBackground = style.lightBackground, darkBackground = style.darkBackground,
            font = style.font, fontPercent = style.fontPercent, corners = style.corners, visual = style.visual)
    }
    val resolved = remember(style, page, pack) { style.resolvePage(page, pack) }
    val shape = RoundedCornerShape(if (small) 12.dp else 20.dp)
    val frame = MaterialTheme.colors.onSurface.copy(alpha = .15f)
    BoxWithConstraints(modifier.fillMaxSize().clip(shape).border(1.dp, frame, shape)) {
        val scale = minOf(maxWidth / 246.dp, maxHeight / 304.dp).coerceIn(.1f, 1.4f)
        val sampleDensity = Density(LocalDensity.current.density * scale, 1f)
        SempliceTheme(settings, normalSystemBars = false, staticPreview = true) {
            val solid = resolved.solid?.let(::Color) ?: MaterialTheme.colors.background
            val photo = if (page == StylePage.PLAYER || page == StylePage.LYRICS)
                photoInk(images, resolved.wallpaper, MaterialTheme.colors.background) else null
            val ink = when (resolved.source) {
                BackgroundSource.COVER -> Color.White
                BackgroundSource.SOLID -> if (solid.luminance() > .179f) Color.Black else Color.White
                else -> if (photo == null) MaterialTheme.colors.onBackground else if (photo.light) Color.Black else Color.White
            }
            CompositionLocalProvider(LocalStylePage provides page, LocalContentColor provides ink) {
                when (resolved.source) {
                    BackgroundSource.COVER -> Box(Modifier.matchParentSize().background(coverWash()))
                    BackgroundSource.SOLID -> Box(Modifier.matchParentSize().background(solid))
                    else -> {
                        val layer = if (page == StylePage.QUEUE && !style.visual.globalWallpaper) {
                            Modifier.matchParentSize().background(MaterialTheme.colors.background).graphicsLayer {
                                alpha = style.visual.queueOpacity.coerceIn(0, 100) / 100f
                            }
                        } else Modifier.matchParentSize()
                        // Keep the editor's still frame on the same contrast path as its live view.
                        Wallpaper(images, resolved.wallpaper, dark, layer, editorPreview = !small || live,
                            posterOnly = !live, thumbnail = !live && !fullSize)
                    }
                }
                // Scale the layout inside the illustration only. Page labels and tap targets stay full size.
                CompositionLocalProvider(LocalDensity provides sampleDensity) {
                    PageIllustration(page, style.visual, small, photo?.backing ?: Color.Transparent)
                }
            }
        }
    }
}

@Composable
private fun coverWash(): Brush = Brush.linearGradient(listOf(
    Color(0xFF443D69), lerp(LocalDecorativeAccent.current, Color(0xFF101224), .58f), Color(0xFF101224)))

@Composable
private fun PageIllustration(page: StylePage, visual: VisualStyle, small: Boolean, backing: Color) {
    val ink = LocalContentColor.current
    val accent = LocalDecorativeAccent.current
    val t = labels()
    val backed = if (backing == Color.Transparent) Modifier else
        Modifier.playerBacking(backing).padding(horizontal = 8.dp, vertical = 3.dp)
    Column(Modifier.fillMaxSize().clearAndSetSemantics {}.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween) {
        ScriptText(if (page == StylePage.GLOBAL) "Semplice" else stringResource(page.label),
            Modifier.align(Alignment.Start).then(backed), maxLines = 1, style = MaterialTheme.typography.h6,
            overflow = TextOverflow.Ellipsis)
        when (page) {
            StylePage.GLOBAL -> {
                ScriptText("Aa  字", style = MaterialTheme.typography.h4, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (color in listOf(accent, ink, MaterialTheme.colors.surface)) {
                        Box(Modifier.size(28.dp).background(color, CircleShape)
                            .border(1.dp, ink.copy(alpha = .15f), CircleShape))
                    }
                }
            }
            StylePage.PLAYER -> {
                val layout = visual.playerLayout
                val coverShape = if (visual.vinylCover || visual.playerCoverIsRound) CircleShape
                    else RoundedCornerShape(visual.playerRadius.dp)
                val side = when (layout) {
                    PlayerLayout.MINIMAL -> 66.dp
                    PlayerLayout.IMMERSIVE -> 120.dp
                    else -> 96.dp
                }
                Box(Modifier.size(side).clip(coverShape).background(coverWash()), contentAlignment = Alignment.Center) {
                    if (visual.vinylCover) Box(Modifier.fillMaxSize().border(20.dp, Color.Black.copy(.7f), CircleShape))
                    GlyphIcon(Glyph.Music, tint = Color.White)
                }
                ScriptText("Aria", backed, maxLines = 1, style = MaterialTheme.typography.subtitle1)
                Box(Modifier.fillMaxWidth().then(backed).height(visual.seekThickness.dp).background(ink.copy(.25f), CircleShape)) {
                    Box(Modifier.fillMaxWidth(.35f).fillMaxHeight().background(ink, CircleShape))
                }
                Row(Modifier.fillMaxWidth().then(backed), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (glyph in listOf(Glyph.Previous, Glyph.Play, Glyph.Next)) GlyphIcon(glyph, tint = ink)
                }
            }
            StylePage.LYRICS -> {
                Column(Modifier.fillMaxWidth().then(backed), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScriptText("微光", style = MaterialTheme.typography.h5, maxLines = 1)
                    CompositionLocalProvider(LocalLyricRole provides TextRole.TRANSLATION) {
                        ScriptText("First light", color = ink.copy(alpha = .75f), maxLines = 1)
                    }
                    CompositionLocalProvider(LocalLyricRole provides TextRole.PRONUNCIATION) {
                        ScriptText("wēi guāng", style = MaterialTheme.typography.caption, maxLines = 1)
                    }
                }
                Box(backed) { GlyphIcon(Glyph.Play, tint = ink) }
            }
            else -> {
                val rows = when (page) {
                    StylePage.SONGS -> listOf(Glyph.Clock to stringResource(R.string.history_title), Glyph.Music to "Aria")
                    StylePage.LIBRARY -> listOf(Glyph.Library to t("专辑", "Albums"), Glyph.Heart to t("收藏", "Favorites"))
                    StylePage.EXPLORE -> listOf(Glyph.Puzzle to t("曲库助手", "Library assistant"), Glyph.Chart to t("统计", "Statistics"))
                    StylePage.SETTINGS -> listOf(Glyph.Palette to stringResource(R.string.theme_cards), Glyph.Font to stringResource(R.string.font_settings))
                    StylePage.QUEUE -> listOf(Glyph.Play to "Aria", Glyph.Music to "Nocturne")
                    else -> listOf(Glyph.Tag to t("标题", "Title"), Glyph.Edit to "Aria")
                }
                Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colors.surface.copy(alpha = LocalCardOpacity.current))) {
                    for ((icon, text) in rows) Row(Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlyphIcon(icon, tint = accent)
                        ScriptText(text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colors.onSurface, style = MaterialTheme.typography.body1)
                    }
                }
                if (page == StylePage.TOOLS || page == StylePage.QUEUE) {
                    GlyphIcon(if (page == StylePage.TOOLS) Glyph.Check else Glyph.Queue, tint = ink)
                } else {
                    Row(Modifier.fillMaxWidth(visual.miniWidth.coerceIn(70, 100) / 100f)
                        .height((visual.miniHeight.coerceIn(56, 88) * .68f).dp)
                        .background(MaterialTheme.colors.surface.copy(.80f), CircleShape).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        GlyphIcon(Glyph.Music, tint = accent, size = 18.dp)
                        if (!small) ScriptText("Aria", Modifier.weight(1f).padding(horizontal = 6.dp),
                            color = MaterialTheme.colors.onSurface, style = MaterialTheme.typography.button, maxLines = 1)
                        GlyphIcon(Glyph.Play, tint = accent, size = 18.dp)
                    }
                }
            }
        }
    }
}
