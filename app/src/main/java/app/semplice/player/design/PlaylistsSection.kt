package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.PlaylistSummary
import app.semplice.player.library.Track
import app.semplice.player.library.orderItems
import app.semplice.player.data.ListRank
import kotlinx.coroutines.flow.flowOf

@Composable
internal fun PlaylistsSection(model: MainViewModel, bottom: Dp, starred: Boolean, selectStarred: (Boolean) -> Unit,
    open: (Long, String) -> Unit) {
    val playlists by model.playlists.collectAsStateWithLifecycle()
    var create by rememberSaveable { mutableStateOf(false) }
    var manage by rememberSaveable { mutableStateOf(false) }
    val scope = if (starred) "playlists:starred" else "playlists:local"
    val ranks = listRanks(model, scope)
    val order = listOrder(model, scope)
    val entries = remember(playlists, starred, ranks, order) {
        orderItems(if (starred) playlists.filter { it.starred } else playlists, ranks, order, { it.id.toString() }, { it.name })
    }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically) {
        PlaylistTab(stringResource(R.string.local_playlists), !starred, Modifier.weight(1f).testTag("playlist-local-tab")) {
            selectStarred(false)
        }
        PlaylistTab(stringResource(R.string.starred_playlists), starred, Modifier.weight(1f).testTag("playlist-starred-tab")) {
            selectStarred(true)
        }
        GlyphButton(Glyph.Plus, stringResource(R.string.new_playlist), { create = true }, Modifier.testTag("new-playlist"))
        ListOrderButton(model, scope, order, glyph = Glyph.More, tag = "playlist-section-menu", extra = { close ->
            DropdownMenuItem({ close(); manage = true }, enabled = entries.isNotEmpty()) {
                Text(stringResource(R.string.playlist_manage))
            }
        }) { entries.map { OrderRow(it.id.toString(), it.name) } }
    }
    val sections = remember(entries, ranks, order) {
        collectionSections(entries, ranks, order, { it.id.toString() }, { it.name })
    }
    PlaylistList(starred, entries, model, bottom, scope, ranks, sections, open)
    if (create) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name), stringResource(R.string.save),
        onClose = { create = false },
        onSubmit = { name -> model.createPlaylist(name, onCreated = { selectStarred(false); create = false }) })
    if (manage) ManagePlaylists(entries, starred, onClose = { manage = false }) { ids ->
        model.managePlaylists(ids, starred)
        manage = false
    }
}

@Composable
private fun PlaylistList(starred: Boolean, entries: List<PlaylistSummary>, model: MainViewModel, bottom: Dp,
    scope: String, ranks: Map<String, ListRank>, sections: Map<String, Int>, open: (Long, String) -> Unit) {
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    holder.SaveableStateProvider(if (starred) "starred" else "local") {
        LibraryItems(entries, bottom, { it.id }, Modifier.testTag("playlist-overview"), alphabet = sections, empty = { EmptyScene(if (starred) Glyph.Star else Glyph.Playlist,
                stringResource(if (starred) R.string.empty_starred_playlists else R.string.empty_playlists),
                stringResource(if (starred) R.string.empty_starred_playlists_hint else R.string.empty_playlists_detail)) }) { value ->
                val flow = remember(value.coverTrackId) { value.coverTrackId?.let(model.library::observeTrack) ?: flowOf<Track?>(null) }
                val track by flow.collectAsStateWithLifecycle(initialValue = null)
                var menu by remember(value.id) { mutableStateOf(false) }
                var rename by rememberSaveable(value.id) { mutableStateOf(false) }
                val cover = coverPicker(model, playlistCoverId(value.id))
                val tile = LocalCollectionGrid.current
                val metrics = LocalCollectionMetrics.current
                Column {
                if (tile) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().clickable { open(value.id, value.name) }.padding(horizontal = 6.dp)) {
                    Artwork(track, model.covers, maxWidth, coverId = playlistCoverId(value.id))
                }
                Row(Modifier.fillMaxWidth().heightIn(min = if (tile) 48.dp else metrics.height.dp).rowActions(active = menu, open = { open(value.id, value.name) }) { menu = true }
                    .padding(start = if (tile) 0.dp else 16.dp, end = if (tile) 0.dp else 8.dp, top = metrics.inset, bottom = metrics.inset), verticalAlignment = Alignment.CenterVertically) {
                    if (!tile) Artwork(track, model.covers, (metrics.cover + 6).dp, coverId = playlistCoverId(value.id))
                    Column(Modifier.weight(1f).padding(horizontal = if (tile) 4.dp else 12.dp)) {
                        Text(value.name, style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pluralStringResource(R.plurals.library_count, value.count, value.count),
                            style = MaterialTheme.typography.caption, color = supportingColor())
                    }
                    val pinned = ranks[value.id.toString()]?.pinned == true
                    if (pinned) GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 15.dp)
                    if (!tile) GlyphButton(if (value.starred) Glyph.StarOn else Glyph.Star,
                        stringResource(if (value.starred) R.string.unstar_playlist else R.string.star_playlist),
                        { model.setPlaylistStar(value.id, !value.starred) }, Modifier.testTag("star-playlist-" + value.id),
                        tint = if (value.starred) LocalDecorativeAccent.current else supportingColor())
                    Box {
                        GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
                        GlassMenu(menu, { menu = false }) {
                            if (tile) DropdownMenuItem({ menu = false; model.setPlaylistStar(value.id, !value.starred) }) {
                                Text(stringResource(if (value.starred) R.string.unstar_playlist else R.string.star_playlist))
                            }
                            PinMenuItem(pinned) { menu = false; model.togglePin(scope, value.id.toString()) }
                            DropdownMenuItem({ menu = false; rename = true }) { Text(stringResource(R.string.rename_playlist)) }
                            DropdownMenuItem({ menu = false; cover() }) { Text(stringResource(R.string.cover_change)) }
                            DropdownMenuItem({ menu = false; model.changeCover(playlistCoverId(value.id), null) }) { Text(stringResource(R.string.cover_reset)) }
                        }
                    }
                    if (rename) InputDialog(stringResource(R.string.rename_playlist), stringResource(R.string.playlist_name),
                        stringResource(R.string.save), initial = value.name, onClose = { rename = false },
                        onSubmit = { model.renamePlaylist(value.id, it); rename = false })
                }
                if (!tile) Divider(Modifier.padding(start = 72.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
            }
        }
    }
}

@Composable
internal fun PlaylistTab(label: String, selected: Boolean, modifier: Modifier, click: () -> Unit) {
    val accent = LocalDecorativeAccent.current
    Box(modifier.heightIn(min = 48.dp).selectable(selected, onClick = click, role = Role.Tab),
        contentAlignment = Alignment.Center) {
        Column(Modifier.width(IntrinsicSize.Max).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, Modifier.padding(vertical = 5.dp), style = MaterialTheme.typography.button,
                color = if (selected) accent else supportingColor(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp))
                .background(if (selected) accent else Color.Transparent))
        }
    }
}

@Composable
private fun ManagePlaylists(entries: List<PlaylistSummary>, starred: Boolean, onClose: () -> Unit, apply: (Set<Long>) -> Unit) {
    var ids by remember { mutableStateOf(emptySet<Long>()) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val verb = stringResource(if (starred) R.string.unstar_playlist else R.string.delete_playlist)
    GlassAlert(onDismissRequest = onClose, title = { Text(stringResource(R.string.playlist_manage)) },
        text = {
            TrackedColumn(Modifier.heightIn(max = 320.dp)) {
                items(entries, key = { it.id }) { item ->
                    val checked = item.id in ids
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) {
                        ids = if (it) ids + item.id else ids - item.id
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = ids.isNotEmpty(), onClick = { if (starred) apply(ids) else confirm = true }) { Text(verb) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } })
    if (confirm) ConfirmDialog(verb, stringResource(R.string.delete_playlist_body), onClose = { confirm = false }, confirm = { apply(ids) })
}
