package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.LibraryCategory
import app.semplice.player.library.PlaylistSummary
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection

@Composable
internal fun LibraryScene(
    model: MainViewModel, playingId: String?, bottom: Dp,
    onPermission: () -> Unit, onImport: () -> Unit, onSettings: () -> Unit,
    onGroup: (TrackFilter, String, String) -> Unit, onPlaylist: (Long, String) -> Unit,
) {
    val count by model.library.count.collectAsStateWithLifecycle(0)
    val scanning by model.library.scanState.collectAsStateWithLifecycle()
    val permitted by model.library.hasPermission.collectAsStateWithLifecycle()
    var category by rememberSaveable { mutableStateOf(LibraryCategory.SONGS) }
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    var newPlaylist by rememberSaveable { mutableStateOf(false) }

    TopLine(stringResource(R.string.app_name), branded = true) {
        GlyphButton(Glyph.Reload, stringResource(R.string.refresh), model.library::requestScan, enabled = !scanning.running)
        GlyphButton(Glyph.Import, stringResource(R.string.import_audio), onImport)
        GlyphButton(Glyph.Settings, stringResource(R.string.settings), onSettings)
    }

    val header: LazyListScope.() -> Unit = {
        item(key = "library-heading") {
            SectionTitle(stringResource(R.string.library_eyebrow), stringResource(R.string.nav_library),
                pluralStringResource(R.plurals.library_count, count, count))
            if (scanning.running) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                Text(stringResource(R.string.library_scanning), Modifier.padding(horizontal = 20.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.caption, color = supportingColor())
            }
            if (scanning.failed) Text(stringResource(R.string.library_scan_incomplete),
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.body2)
        }
        if (!permitted) item(key = "library-permission") { PermissionCard(onPermission, onImport) }
        item(key = "library-categories") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LibraryCategory.entries.forEach { item ->
                    ChoicePill(stringResource(item.label), item == category, { category = item },
                        modifier = Modifier.testTag("library-" + item.name))
                }
            }
        }
        if (category == LibraryCategory.SONGS || category == LibraryCategory.FAVORITES) item(key = "library-sort") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(category.label), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                SortMenu(order, { order = it })
            }
        }
        if (category == LibraryCategory.PLAYLISTS) item(key = "library-playlist-new") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { newPlaylist = true }) {
                    GlyphIcon(Glyph.Plus, size = 18.dp)
                    Text(stringResource(R.string.new_playlist), Modifier.padding(start = 8.dp))
                }
            }
        }
    }

    when (category) {
        LibraryCategory.SONGS -> SongList(model, TrackSelection(order = order), playingId, bottom,
            R.string.empty_library, R.string.empty_library_detail, header = header)
        LibraryCategory.FAVORITES -> SongList(model, TrackSelection(TrackFilter.FAVORITES, order = order), playingId, bottom,
            R.string.empty_favorites, R.string.empty_favorites_detail, header = header)
        LibraryCategory.PLAYLISTS -> {
            val playlists by model.playlists.collectAsStateWithLifecycle()
            LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
                header()
                if (playlists.isEmpty()) item { EmptyScene(Glyph.Queue, stringResource(R.string.empty_playlists),
                    stringResource(R.string.empty_playlists_detail)) }
                items(playlists, key = { it.id }) { value ->
                    CollectionRow(Glyph.Queue, value.name, value.count) { onPlaylist(value.id, value.name) }
                }
            }
        }
        else -> GroupList(model, category.group, bottom, header, onGroup)
    }

    if (newPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { newPlaylist = false },
        onSubmit = { model.createPlaylist(it); newPlaylist = false })
}

@Composable
internal fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val accent = MaterialTheme.colors.primary
    val tint = if (selected) accent else MaterialTheme.colors.onSurface
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (selected) accent.copy(alpha = .12f) else MaterialTheme.colors.surface)
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = tint, style = MaterialTheme.typography.button, maxLines = 1) }
}

@Composable
private fun PermissionCard(onPermission: () -> Unit, onImport: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        color = MaterialTheme.colors.primary.copy(alpha = .08f), shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.subtitle1)
            Text(stringResource(R.string.permission_body), Modifier.padding(top = 3.dp), style = MaterialTheme.typography.body2, color = supportingColor())
            TextButton(onClick = onPermission) { Text(stringResource(R.string.permission_allow)) }
            TextButton(onClick = onImport) { Text(stringResource(R.string.import_audio)) }
        }
    }
}

@Composable
private fun SortMenu(order: TrackOrder, onSort: (TrackOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyph.Sort, stringResource(R.string.sort), { open = true })
        DropdownMenu(open, { open = false }) {
            TrackOrder.entries.forEach { item ->
                DropdownMenuItem(onClick = { onSort(item); open = false }) {
                    Text(stringResource(item.label), Modifier.weight(1f))
                    if (item == order) GlyphIcon(Glyph.Check, tint = MaterialTheme.colors.primary)
                }
            }
        }
    }
}

@Composable
private fun CollectionRow(glyph: Glyph, name: String, count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colors.primary.copy(alpha = .11f))
            .padding(10.dp), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, tint = MaterialTheme.colors.primary, size = 20.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(name, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(R.plurals.track_count, count, count),
                style = MaterialTheme.typography.caption, color = supportingColor())
        }
        GlyphIcon(Glyph.Forward, tint = supportingColor(), size = 19.dp)
    }
    Divider(Modifier.padding(start = 72.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
}

@Composable
private fun GroupList(
    model: MainViewModel, group: TrackFilter, bottom: Dp, header: LazyListScope.() -> Unit,
    onGroup: (TrackFilter, String, String) -> Unit,
) {
    val groups = remember(group) { model.library.groups(group) }.collectAsLazyPagingItems()
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        header()
        if (groups.itemCount == 0 && groups.loadState.refresh is LoadState.NotLoading) item {
            EmptyScene(Glyph.Library, stringResource(R.string.empty_library))
        }
        items(groups.itemCount, key = groups.itemKey { "group:" + it.id }) { i ->
            val item = groups[i] ?: return@items
            val name = when {
                item.id == "documents" && group == TrackFilter.FOLDER -> stringResource(R.string.selected_files)
                item.name.isNotBlank() -> item.name
                group == TrackFilter.ALBUM -> stringResource(R.string.unknown_album)
                group == TrackFilter.ARTIST -> stringResource(R.string.unknown_artist)
                else -> stringResource(R.string.unknown_folder)
            }
            CollectionRow(if (group == TrackFilter.FOLDER) Glyph.Import else Glyph.Music, name, item.count) {
                onGroup(group, item.id, name)
            }
        }
        pageLoadState(groups.loadState.refresh, groups::retry)
    }
}

@Composable
internal fun GroupDetailScene(
    model: MainViewModel, group: TrackFilter, key: String, title: String, now: String?, bottom: Dp, onBack: () -> Unit,
) {
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    TopLine(title, onBack) { SortMenu(order, { order = it }) }
    SongList(model, TrackSelection(group, key, order = order), now, bottom, R.string.empty_library)
}

@Composable
internal fun PlaylistDetailScene(
    model: MainViewModel, id: Long, fallbackName: String, now: String?, bottom: Dp, onBack: () -> Unit,
) {
    val playlists by model.playlists.collectAsStateWithLifecycle()
    val title = playlists.firstOrNull { it.id == id }?.name ?: fallbackName
    var menu by remember { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    TopLine(title, onBack) {
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; showRename = true }) { Text(stringResource(R.string.rename_playlist)) }
                DropdownMenuItem({ menu = false; confirmDelete = true }) { Text(stringResource(R.string.delete_playlist)) }
            }
        }
    }
    SongList(model, TrackSelection(TrackFilter.PLAYLIST, id.toString()), now, bottom, R.string.empty_playlist,
        playlistId = id)
    if (showRename) InputDialog(stringResource(R.string.rename_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), initial = title, onClose = { showRename = false },
        onSubmit = { model.renamePlaylist(id, it); showRename = false })
    if (confirmDelete) ConfirmDialog(stringResource(R.string.delete_playlist), stringResource(R.string.delete_playlist_body),
        onClose = { confirmDelete = false }, confirm = { model.deletePlaylist(id); onBack() })
}

@Composable
internal fun SongList(
    model: MainViewModel, selection: TrackSelection, playingId: String?, bottom: Dp,
    empty: Int, detail: Int? = null, playlistId: Long? = null, header: LazyListScope.() -> Unit = {},
) {
    val songs = remember(selection) { model.library.tracks(selection) }.collectAsLazyPagingItems()
    val favorites by model.favorites.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp), modifier = Modifier.testTag("song-list")) {
        header()
        if (songs.itemCount == 0 && songs.loadState.refresh is LoadState.NotLoading) item {
            EmptyScene(Glyph.Music, stringResource(empty), detail?.let { stringResource(it) })
        }
        items(songs.itemCount, key = songs.itemKey { "track:" + it.id }) { index ->
            val track = songs[index] ?: return@items
            TrackRow(model, track, track.id in favorites, track.id == playingId, playlistId) {
                model.play(track, selection)
            }
        }
        val load = if (songs.loadState.refresh is LoadState.NotLoading) songs.loadState.append else songs.loadState.refresh
        pageLoadState(load, songs::retry)
    }
}

@Composable
private fun TrackRow(
    model: MainViewModel, track: Track, favored: Boolean, playing: Boolean, playlistId: Long?, onPlay: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var playlistPicker by rememberSaveable { mutableStateOf(false) }
    var createPlaylist by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 65.dp).background(if (playing) color.primary.copy(alpha = .08f) else color.background.copy(alpha = 0f))
            .clickable(onClickLabel = stringResource(R.string.play), onClick = onPlay)
            .testTag("track:" + track.id).padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track, model.covers, 46.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(track.title.ifBlank { stringResource(R.string.unknown_title) }, style = MaterialTheme.typography.subtitle1,
                color = if (playing) color.primary else color.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val description = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString("  ·  ")
            Text(description.ifBlank { stringResource(R.string.unknown_artist) }, style = MaterialTheme.typography.caption,
                color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (favored) GlyphIcon(Glyph.HeartOn, tint = color.primary, size = 15.dp)
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; model.toggleFavorite(track.id) }) {
                    Text(stringResource(if (favored) R.string.favorite_remove else R.string.favorite_add))
                }
                DropdownMenuItem({ menu = false; model.addToQueue(track, true) }) { Text(stringResource(R.string.play_next)) }
                DropdownMenuItem({ menu = false; model.addToQueue(track, false) }) { Text(stringResource(R.string.add_to_queue)) }
                DropdownMenuItem({ menu = false; playlistPicker = true }) { Text(stringResource(R.string.add_to_playlist)) }
                if (playlistId != null) DropdownMenuItem({ menu = false; model.removeFromPlaylist(playlistId, track) }) {
                    Text(stringResource(R.string.remove_from_playlist))
                }
            }
        }
    }
    Divider(Modifier.padding(start = 78.dp), color = color.onSurface.copy(alpha = .08f))

    if (playlistPicker) {
        val options by model.playlists.collectAsStateWithLifecycle()
        PlaylistPicker(options, { playlistPicker = false }, { playlistPicker = false; createPlaylist = true }) { id ->
            model.addToPlaylist(id, track); playlistPicker = false
        }
    }
    if (createPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { createPlaylist = false },
        onSubmit = { model.createPlaylist(it, track.id); createPlaylist = false })
}

@Composable
private fun PlaylistPicker(items: List<PlaylistSummary>, onClose: () -> Unit, onNew: () -> Unit, onSelect: (Long) -> Unit) {
    AlertDialog(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.add_to_playlist)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(items, key = { it.id }) { playlist ->
                    Text(playlist.name, Modifier.fillMaxWidth().clickable { onSelect(playlist.id) }.padding(vertical = 14.dp))
                }
                if (items.isEmpty()) item { Text(stringResource(R.string.empty_playlists)) }
            }
        },
        confirmButton = { TextButton(onClick = onNew) { Text(stringResource(R.string.new_playlist)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun LazyListScope.pageLoadState(state: LoadState, retry: () -> Unit) {
    when (state) {
        LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp)) }
        is LoadState.Error -> item {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.action_failed))
                TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
            }
        }
        is LoadState.NotLoading -> Unit
    }
}

private val LibraryCategory.label: Int get() = when (this) {
    LibraryCategory.SONGS -> R.string.category_songs
    LibraryCategory.ALBUMS -> R.string.category_albums
    LibraryCategory.ARTISTS -> R.string.category_artists
    LibraryCategory.FOLDERS -> R.string.category_folders
    LibraryCategory.FAVORITES -> R.string.category_favorites
    LibraryCategory.PLAYLISTS -> R.string.category_playlists
}
private val LibraryCategory.group: TrackFilter get() = when (this) {
    LibraryCategory.ALBUMS -> TrackFilter.ALBUM
    LibraryCategory.ARTISTS -> TrackFilter.ARTIST
    else -> TrackFilter.FOLDER
}
private val TrackOrder.label: Int get() = when (this) {
    TrackOrder.TITLE -> R.string.sort_title
    TrackOrder.ARTIST -> R.string.sort_artist
    TrackOrder.RECENT -> R.string.sort_recent
}
