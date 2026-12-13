package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.PlaylistHeader
import app.semplice.player.library.PlaylistSummary
import app.semplice.player.library.Track
import kotlinx.coroutines.flow.flowOf

@Composable
internal fun LibraryCover(model: MainViewModel, track: Track?, modifier: Modifier, overrideId: String? = null) {
    val cache = model.covers
    val version by remember(track?.id) { track?.let { cache.revision(it.id) } ?: flowOf(0L) }.collectAsStateWithLifecycle(0L)
    val ownVersion by remember(overrideId) { overrideId?.let(cache::revision) ?: flowOf(0L) }.collectAsStateWithLifecycle(0L)
    key(overrideId, track?.id) {
        val bitmap by produceState<Bitmap?>(null, version, ownVersion, track) {
            val pixels = if (overrideId == null) 448 else 640
            value = overrideId?.let { cache.loadOverride(it, pixels) } ?: track?.let { cache.load(it, pixels) }
        }
        CoverImage(bitmap, modifier, fallbackInk = LocalDecorativeAccent.current)
    }
}

@Composable
internal fun AlbumTile(model: MainViewModel, track: Track?, name: String, count: Int, pinned: Boolean,
    pin: () -> Unit, open: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(LocalStyleSettings.current.visual.coverRadius.coerceIn(0, 40).dp)
    Column(Modifier.fillMaxWidth().rowActions(true, menu, open) { menu = true }) {
        LibraryCover(model, track, Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).testTag("album-cover"))
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                ScriptText(name, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val total = pluralStringResource(R.plurals.track_count, count, count)
                ScriptText(listOfNotNull(track?.artist?.takeIf { it.isNotBlank() }, total).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (pinned) GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 14.dp)
            Box {
                GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
                GlassMenu(menu, { menu = false }) { PinMenuItem(pinned) { menu = false; pin() } }
            }
        }
    }
}

@Composable
internal fun PlaylistHero(model: MainViewModel, id: Long, title: String, playlist: PlaylistSummary?, change: () -> Unit) {
    val track by remember(playlist?.coverTrackId) {
        playlist?.coverTrackId?.let(model.library::observeTrack) ?: flowOf<Track?>(null)
    }.collectAsStateWithLifecycle(null)
    val style = LocalStyleSettings.current.visual.playlistHeader
    val label = stringResource(R.string.cover_change)
    val coverId = playlistCoverId(id)
    val count = playlist?.count ?: 0
    val info = pluralStringResource(R.plurals.track_count, count, count)
    val edit = Modifier.clickable(onClickLabel = label, onClick = change).testTag("playlist-cover")
    val shape = artworkShape()
    val titleStyle = MaterialTheme.typography.h5
    @Composable fun labels(align: TextAlign, banner: Boolean = false) {
        ScriptText(title, color = if (banner) Color.White else MaterialTheme.colors.onSurface, textAlign = align,
            style = titleStyle, maxLines = 3, overflow = TextOverflow.Ellipsis)
        ScriptText(info, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.body2,
            color = if (banner) Color.White.copy(alpha = .92f) else supportingColor(), textAlign = align)
    }
    when (style) {
        PlaylistHeader.SIDE -> BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            val cover = minOf(maxWidth * .42f, 180.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LibraryCover(model, track, Modifier.size(cover).clip(shape).then(edit), coverId)
                Column(Modifier.weight(1f)) { labels(TextAlign.Start) }
            }
        }
        PlaylistHeader.CENTER -> Column(Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            LibraryCover(model, track, Modifier.widthIn(max = 290.dp).fillMaxWidth(.68f).aspectRatio(1f).clip(shape).then(edit), coverId)
            Spacer(Modifier.height(12.dp))
            labels(TextAlign.Center)
        }
        PlaylistHeader.BANNER -> Box(Modifier.fillMaxWidth().heightIn(min = 228.dp).then(edit)) {
            LibraryCover(model, track, Modifier.matchParentSize(), coverId)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = .07f), Color.Black.copy(alpha = .86f)))))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) { labels(TextAlign.Start, true) }
        }
    }
}
