package app.semplice.player.design

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.NowPlaying
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Surface as MiuixSurface

internal enum class Tab(@StringRes val title: Int, val glyph: Glyph) {
    Library(R.string.nav_library, Glyph.Library),
    Search(R.string.nav_search, Glyph.Search),
    Sources(R.string.nav_sources, Glyph.Source),
}

@Composable
internal fun BottomChrome(
    activeTab: Tab,
    now: NowPlaying,
    backdrop: Backdrop?,
    model: MainViewModel,
    onTab: (Tab) -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)
            .widthIn(max = 544.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val song = now.song
        if (song != null) {
            val track by remember(song.id) { model.library.observeTrack(song.id) }.collectAsStateWithLifecycle(initialValue = null)
            ChromeFrame(backdrop, Modifier.fillMaxWidth().testTag("mini-player")) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp))
                            .clickable(onClickLabel = stringResource(R.string.open_player), onClick = onOpenPlayer)
                            .testTag("open-full-player"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(track, model.covers, 40.dp)
                        Column(Modifier.padding(horizontal = 11.dp, vertical = 3.dp)) {
                            Text(song.title.ifBlank { stringResource(R.string.unknown_title) },
                                style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) },
                                style = MaterialTheme.typography.caption, color = supportingColor(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    GlyphButton(if (now.showPause) Glyph.Pause else Glyph.Play,
                        stringResource(if (now.showPause) R.string.pause else R.string.play), model.playback::toggle)
                    GlyphButton(Glyph.Next, stringResource(R.string.next), model.playback::next, enabled = now.hasNext)
                }
            }
        }
        ChromeFrame(backdrop, Modifier.fillMaxWidth().testTag(if (backdrop != null) "glass-bottom" else "solid-bottom")) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(4.dp)) {
                val segment = maxWidth / Tab.entries.size
                val selected = animateFloatAsState(activeTab.ordinal.toFloat(), spring(dampingRatio = .83f, stiffness = 460f),
                    label = "bottom lens")
                val shape = RoundedCornerShape(28.dp)
                val accent = MaterialTheme.colors.primary.copy(alpha = if (backdrop == null) .13f else .19f)
                Box(Modifier.matchParentSize()) {
                    val lens = if (backdrop == null) Modifier else Modifier.drawBackdrop(
                        backdrop = backdrop, shape = { shape },
                        effects = { blur(6.dp.toPx()); lens(11.dp.toPx(), 14.dp.toPx()) },
                        onDrawSurface = { drawRect(accent) },
                    )
                    Box(
                        Modifier.offset { IntOffset((segment.toPx() * selected.value).roundToInt(), 0) }.width(segment).fillMaxHeight()
                            .then(lens).clip(shape).then(if (backdrop == null) Modifier.background(accent) else Modifier),
                    )
                }
                Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                    Tab.entries.forEach { tab ->
                        val label = stringResource(tab.title)
                        val tint = if (tab == activeTab) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface
                        Column(
                            Modifier.weight(1f).heightIn(min = 54.dp).clip(shape)
                                .selectable(selected = tab == activeTab, onClick = { onTab(tab) }, role = Role.Tab)
                                .testTag("tab-" + tab.name).padding(horizontal = 3.dp, vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            GlyphIcon(tab.glyph, tint = tint, size = 21.dp)
                            Text(label, style = MaterialTheme.typography.caption, color = tint,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChromeFrame(backdrop: Backdrop?, modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(34.dp)
    val colors = MaterialTheme.colors
    val base = colors.surface
    val tint = base.copy(alpha = if (colors.isLight) .66f else .77f)
    val edge = if (colors.isLight) colors.onSurface.copy(alpha = .12f) else Color.White.copy(alpha = .16f)
    val material = if (backdrop == null) Modifier else Modifier.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = { vibrancy(); blur(9.dp.toPx()); lens(20.dp.toPx(), 24.dp.toPx()) },
        onDrawSurface = { drawRect(tint) },
    )
    MiuixSurface(
        modifier = modifier.then(material),
        shape = shape,
        color = if (backdrop != null) Color.Transparent else base,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, edge),
        shadowElevation = if (backdrop != null) 0.dp else 3.dp,
        content = content,
    )
}
