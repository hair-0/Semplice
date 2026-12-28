package app.semplice.player.design

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Surface
import androidx.compose.material.Checkbox
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.MainViewModel
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.QueueSong
import java.util.Locale

@Composable
internal fun QueueSheet(model: MainViewModel, now: NowPlaying, modeNotice: app.semplice.player.playback.PlaybackMode?, close: () -> Unit) {
    val blur = isGlassBlurAvailable(includeLiquid = true)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ApplyWindowFrost(blur)
        val corners = LocalCornerRadius.current
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().clickable(onClick = close))
            Surface(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(.76f),
                shape = RoundedCornerShape(topStart = corners, topEnd = corners), color = androidx.compose.ui.graphics.Color.Transparent) {
                val style = LocalStyleSettings.current
                val dark = !MaterialTheme.colors.isLight
                val pack = if (dark) app.semplice.player.data.ThemePack.DARK else app.semplice.player.data.ThemePack.LIGHT
                val page = app.semplice.player.data.StylePage.QUEUE
                val background = style.background(pack, page)
                androidx.compose.runtime.CompositionLocalProvider(LocalStylePage provides page) {
                    Box {
                        val opacity = if (style.visual.globalWallpaper) 100 else style.visual.queueOpacity.coerceIn(0, 100)
                        if (opacity > 0) {
                            Wallpaper(model.themeImages, background, dark, Modifier.matchParentSize().graphicsLayer {
                                alpha = opacity / 100f
                            })
                        }
                        Column { QueueScene(model, now, close) }
                    }
                }
            }
            if (modeNotice != null) ModeNotice(modeNotice, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun QueueScene(model: MainViewModel, now: NowPlaying, onBack: () -> Unit) {
    val playback = model.playback
    val queue by playback.queue.collectAsStateWithLifecycle()
    val showRanks = LocalStyleSettings.current.queueNumbers
    val numberWidth = rankWidth(queue.size)
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val centering = rememberCenterRow(list)
    val scroll = androidx.compose.runtime.rememberCoroutineScope()
    val keys = remember(queue) { queue.map { it.entryId } }
    // Do not send large, volatile queue identifiers through Android saved state.
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(emptySet<String>()) }
    val queueIds = remember(keys) { keys.toSet() }
    val chosen = remember(selected, queueIds) { selected.intersect(queueIds) }
    LaunchedEffect(queueIds) { selected = selected.intersect(queueIds) }
    fun remove(entries: Set<String>) {
        if (now.song?.entryId in entries || entries == queueIds) confirm = entries
        else if (!playback.removeEntries(keys, entries)) model.showMessage(R.string.queue_changed)
    }
    fun move(song: QueueSong, by: Int, select: Set<String>) {
        if (!playback.moveEntries(keys, select, song.entryId, by)) model.showMessage(R.string.queue_changed)
    }
    TopLine(stringResource(if (editing) R.string.queue_edit else R.string.queue), onBack) {
        if (editing) PillAction(onClick = { editing = false; selected = emptySet() }, modifier = Modifier.testTag("queue-edit-done")) {
            Text(stringResource(R.string.done))
        }
        else {
            if (queue.isNotEmpty()) Text(stringResource(R.string.queue_position, now.index + 1, queue.size),
                style = MaterialTheme.typography.caption, color = supportingColor())
            GlyphButton(Glyph.Locate, stringResource(R.string.locate_song), {
                val index = queue.indexOfFirst { it.entryId == now.song?.entryId }
                if (index >= 0) scroll.launch { centering.center(index, queue[index].entryId) }
            }, Modifier.testTag("queue-locate"), enabled = now.song != null)
            ModeButton(playback, now, supportingColor(), LocalDecorativeAccent.current, "queue-mode")
            GlyphButton(Glyph.Edit, stringResource(R.string.queue_edit), { editing = true; selected = queueIds },
                Modifier.testTag("queue-edit"), enabled = queue.isNotEmpty())
        }
    }
    if (editing) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SelectAll(chosen.size, keys.size, Modifier.weight(1f).testTag("queue-select-all")) {
            selected = if (it) queueIds else emptySet()
        }
        GlyphButton(Glyph.Heart, stringResource(R.string.favorite_add), {
            model.favoriteQueue(queue.filter { it.entryId in chosen })
        }, Modifier.testTag("queue-favorite-batch"), enabled = chosen.isNotEmpty())
        GlyphButton(Glyph.Trash, stringResource(R.string.remove_from_queue), { confirm = chosen },
            Modifier.testTag("queue-remove-batch"), enabled = chosen.isNotEmpty())
    }
    TrackedColumn(Modifier.fillMaxWidth().navigationBarsPadding().testTag("queue-list"), state = list,
        contentPadding = centering.padding(12.dp)) {
        if (queue.isEmpty()) item { EmptyScene(Glyph.Queue, stringResource(R.string.empty_queue)) }
        itemsIndexed(queue, key = { _, song -> song.entryId }) { index, song ->
            val id = song.entryId
            val check = { selected = if (id in chosen) selected - id else selected + id }
            QueueRow(model, song, if (showRanks) index + 1 else null, numberWidth, id == now.song?.entryId, editing, id in chosen,
                modifier = (if (LocalStyleSettings.current.visual.pageMotion) Modifier.animateItem() else Modifier)
                    .then(if (centering.highlight == id) Modifier.background(LocalDecorativeAccent.current.copy(alpha = .2f))
                        else Modifier).testTag("queue-row:$id"),
                onPlay = { if (editing) check() else playback.playQueued(id) },
                drag = { move(song, it, chosen) },
                moveUp = if (index > 0) ({ move(song, -1, emptySet()) }) else null,
                moveDown = if (index < queue.lastIndex) ({ move(song, 1, emptySet()) }) else null,
                remove = { remove(setOf(id)) })
        }
    }
    if (confirm.isNotEmpty()) {
        val includesCurrent = now.song?.entryId in confirm
        val clearQueue = confirm == queueIds
        val message = when {
            clearQueue -> stringResource(R.string.queue_clear_confirm)
            includesCurrent -> stringResource(R.string.queue_remove_current)
            else -> pluralStringResource(R.plurals.queue_remove_selected, confirm.size, confirm.size)
        }
        ConfirmDialog(stringResource(R.string.remove_from_queue), message,
            onClose = { confirm = emptySet() }, confirm = {
                if (!playback.removeEntries(keys, confirm, includesCurrent || clearQueue)) {
                    model.showMessage(R.string.queue_changed)
                }
                confirm = emptySet()
            })
    }
}

@Composable
private fun QueueRow(model: MainViewModel, song: QueueSong, rank: Int?, numberWidth: androidx.compose.ui.unit.Dp, playing: Boolean, editing: Boolean, selected: Boolean,
    modifier: Modifier, onPlay: () -> Unit, drag: (Int) -> Unit, moveUp: (() -> Unit)?, moveDown: (() -> Unit)?, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val locate = LocalLocateSong.current
    val colors = MaterialTheme.colors
    val track by remember(song.id) { model.library.observeTrack(song.id) }.collectAsStateWithLifecycle(null)
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp)
        .background(if (selected || playing) LocalDecorativeAccent.current.copy(alpha = .14f) else androidx.compose.ui.graphics.Color.Transparent)
        .rowActions(!editing, menu, onPlay) { menu = true }
        .padding(start = if (rank != null) 4.dp else 16.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (rank != null) RankLabel(rank, numberWidth, "queue-number:" + song.entryId)
        if (editing) Checkbox(selected, { onPlay() }, Modifier.testTag("queue-select:" + song.entryId))
        else Box(contentAlignment = Alignment.Center) {
            CoverImage(playerArtwork(model, song, track, 128), Modifier.size(34.dp).clip(artworkShape()))
            if (playing) Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .50f),
                artworkShape()), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.Play, tint = androidx.compose.ui.graphics.Color.White, size = 17.dp)
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(songTitle(song.id, song.title).ifBlank { stringResource(R.string.unknown_title) },
                style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) },
                style = MaterialTheme.typography.caption, color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (editing) DragOrderHandle(song.entryId, 61.dp, moveUp != null, moveDown != null, drag)
        else Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) {
                    if (track != null) DropdownMenuItem({ menu = false; locate(song.id) }) { Text(stringResource(R.string.locate_song)) }
                DropdownMenuItem({ menu = false; model.favoriteQueue(listOf(song)) }) { Text(stringResource(R.string.favorite_add)) }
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
