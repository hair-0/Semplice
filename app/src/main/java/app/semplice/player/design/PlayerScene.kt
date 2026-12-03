package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.QueueSong
import java.util.Locale

@Composable
internal fun QueueScene(playback: PlaybackClient, now: NowPlaying, onBack: () -> Unit) {
    val queue by playback.queue.collectAsStateWithLifecycle()
    TopLine(stringResource(R.string.queue), onBack) {
        if (queue.isNotEmpty()) Text(stringResource(R.string.queue_position, now.index + 1, queue.size),
            Modifier.padding(end = 12.dp), style = MaterialTheme.typography.caption, color = supportingColor())
        ModeButton(playback, now, supportingColor(), LocalDecorativeAccent.current, "queue-mode")
    }
    LazyColumn(
        Modifier.fillMaxWidth().navigationBarsPadding().testTag("queue-list"),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        if (queue.isEmpty()) item { EmptyScene(Glyph.Queue, stringResource(R.string.empty_queue)) }
        itemsIndexed(queue) { index, song ->
            QueueRow(song, index == now.index, { playback.playQueued(index) },
                moveUp = if (index > 0) ({ playback.move(index, index - 1) }) else null,
                moveDown = if (index < queue.lastIndex) ({ playback.move(index, index + 1) }) else null,
                remove = { playback.remove(index) },
            )
        }
    }
}

@Composable
private fun QueueRow(song: QueueSong, selected: Boolean, onPlay: () -> Unit,
                     moveUp: (() -> Unit)?, moveDown: (() -> Unit)?, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .background(if (selected) LocalDecorativeAccent.current.copy(alpha = .14f) else colors.background)
            .clickable(onClickLabel = stringResource(R.string.play), onClick = onPlay)
            .padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(if (selected) Glyph.Play else Glyph.Music, tint = colors.primary, size = 21.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(song.title.ifBlank { stringResource(R.string.unknown_title) },
                style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) },
                style = MaterialTheme.typography.caption, color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                if (moveUp != null) DropdownMenuItem({ menu = false; moveUp() }) { Text(stringResource(R.string.move_up)) }
                if (moveDown != null) DropdownMenuItem({ menu = false; moveDown() }) { Text(stringResource(R.string.move_down)) }
                DropdownMenuItem({ menu = false; remove() }) { Text(stringResource(R.string.remove_from_queue)) }
            }
        }
    }
    Divider(Modifier.padding(start = 53.dp), color = colors.onSurface.copy(alpha = .08f))
}

internal fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000L
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
