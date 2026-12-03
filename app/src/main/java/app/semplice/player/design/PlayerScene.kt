package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.QueueSong
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun FullPlayer(
    model: MainViewModel, now: NowPlaying, queueOpen: Boolean, onQueue: (Boolean) -> Unit, onClose: () -> Unit,
    onMetadata: (QueueSong) -> Unit,
) {
    if (queueOpen) {
        QueueScene(model.playback, now, onClose)
        return
    }
    val color = MaterialTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphButton(Glyph.Down, stringResource(R.string.close_player), onClose)
        Text(stringResource(R.string.now_playing), Modifier.weight(1f).padding(horizontal = 7.dp),
            style = MaterialTheme.typography.overline, color = color.primary)
        now.song?.let { song ->
            GlyphButton(Glyph.Info, stringResource(R.string.metadata_title), { onMetadata(song) },
                modifier = Modifier.testTag("show-metadata"))
        }
    }
    val song = now.song
    if (song == null) {
        EmptyScene(Glyph.Music, stringResource(R.string.empty_queue))
        return
    }
    val track by remember(song.id) { model.library.observeTrack(song.id) }.collectAsStateWithLifecycle(initialValue = null)
    val favorites by model.favorites.collectAsStateWithLifecycle()
    val favorite = song.id in favorites
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("full-player"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(
            Modifier.weight(1f).widthIn(max = 480.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Artwork(track, model.covers, maxWidth.coerceAtMost(360.dp), large = true)
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 4.dp)) {
                        Text(song.title.ifBlank { stringResource(R.string.unknown_title) },
                            style = MaterialTheme.typography.h5, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val subtitle = listOf(song.artist, song.album).filter(String::isNotBlank).joinToString("  ·  ")
                        Text(subtitle.ifBlank { stringResource(R.string.unknown_artist) },
                            style = MaterialTheme.typography.body2, color = supportingColor(),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (track != null) GlyphButton(if (favorite) Glyph.HeartOn else Glyph.Heart,
                        stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add),
                        { model.toggleFavorite(song.id) }, tint = color.primary)
                }
            }
            if (now.error) item {
                Text(stringResource(R.string.failed_playback), style = MaterialTheme.typography.body2, color = color.error)
            }
            if (now.buffering) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().background(color.background)
            .testTag("player-controls").padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
            SeekBar(model.playback, now, track?.durationMs ?: 0L)
            Transport(model.playback, now) { onQueue(true) }
        }
    }
}

@Composable
private fun SeekBar(playback: PlaybackClient, now: NowPlaying, hintedDuration: Long) {
    val duration = now.durationMs.takeIf { it > 0 } ?: hintedDuration
    val owner = LocalLifecycleOwner.current
    var position by remember(now.song?.id) { mutableLongStateOf(playback.positionMs()) }
    var dragging by remember(now.song?.id) { mutableStateOf(false) }
    var target by remember(now.song?.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(playback, now.song?.id, now.showPause, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                if (!dragging) position = playback.positionMs()
                delay(if (now.showPause) 200 else 400)
            }
        }
    }
    val displayed = if (dragging) target.toLong() else position
    val seekLabel = stringResource(R.string.seek)
    Slider(
        value = displayed.toFloat().coerceIn(0f, duration.coerceAtLeast(1L).toFloat()),
        onValueChange = { value -> dragging = true; target = value },
        onValueChangeFinished = {
            if (dragging) {
                position = target.toLong()
                playback.seekTo(position)
                dragging = false
            }
        },
        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(), enabled = duration > 0,
        modifier = Modifier.fillMaxWidth().testTag("seek").semantics { contentDescription = seekLabel },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(displayed), Modifier.testTag("elapsed-time"), style = MaterialTheme.typography.caption, color = supportingColor())
        Text(formatTime(duration), style = MaterialTheme.typography.caption, color = supportingColor())
    }
}

@Composable
private fun Transport(playback: PlaybackClient, now: NowPlaying, onQueue: () -> Unit) {
    val colors = MaterialTheme.colors
    val repeatLabel = when (now.repeat) {
        Player.REPEAT_MODE_ONE -> R.string.repeat_one
        Player.REPEAT_MODE_ALL -> R.string.repeat_all
        else -> R.string.repeat_off
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(if (now.repeat == Player.REPEAT_MODE_ONE) Glyph.RepeatOne else Glyph.Repeat,
            stringResource(repeatLabel), playback::repeat, modifier = Modifier.testTag("player-repeat"),
            tint = if (now.repeat == 0) supportingColor() else LocalDecorativeAccent.current)
        GlyphButton(Glyph.Previous, stringResource(R.string.previous), playback::previous)
        Button(
            onClick = playback::toggle, modifier = Modifier.size(64.dp).testTag("play-toggle"),
            shape = CircleShape, contentPadding = PaddingValues(0.dp),
            colors = ButtonDefaults.buttonColors(
                backgroundColor = LocalDecorativeAccent.current.copy(alpha = .22f).compositeOver(colors.surface),
                contentColor = colors.onSurface,
            ),
            elevation = ButtonDefaults.elevation(defaultElevation = 3.dp),
        ) {
            GlyphIcon(if (now.showPause) Glyph.Pause else Glyph.Play,
                stringResource(if (now.showPause) R.string.pause else R.string.play), tint = colors.onSurface, size = 30.dp)
        }
        GlyphButton(Glyph.Next, stringResource(R.string.next), playback::next, enabled = now.hasNext)
        GlyphButton(Glyph.Queue, stringResource(R.string.queue), onQueue, modifier = Modifier.testTag("show-queue"))
    }
}

@Composable
private fun QueueScene(playback: PlaybackClient, now: NowPlaying, onBack: () -> Unit) {
    val queue by playback.queue.collectAsStateWithLifecycle()
    TopLine(stringResource(R.string.queue), onBack) {
        if (queue.isNotEmpty()) Text(stringResource(R.string.queue_position, now.index + 1, queue.size),
            Modifier.padding(end = 12.dp), style = MaterialTheme.typography.caption, color = supportingColor())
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
