package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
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
