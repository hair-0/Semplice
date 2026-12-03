package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull

@Composable
internal fun SongsScene(model: MainViewModel, playingId: String?, bottom: Dp, onHistory: () -> Unit, onDownloads: () -> Unit) {
    val count by model.library.count.collectAsStateWithLifecycle(0)
    val scanning by model.library.scanState.collectAsStateWithLifecycle()
    val preferences by model.settings.collectAsStateWithLifecycle()
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    TopLine(stringResource(R.string.local_library)) {
        Text(pluralStringResource(R.plurals.library_count, count, count),
            style = MaterialTheme.typography.caption, color = supportingColor())
        SortMenu(order, { order = it })
    }
    if (scanning.running || scanning.failed) {
            if (scanning.running) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                Text(stringResource(R.string.library_scanning), Modifier.padding(horizontal = 20.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.caption, color = supportingColor())
            }
            if (scanning.failed) Text(stringResource(R.string.library_scan_incomplete),
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.body2)
    }
    val alphabetFlow = remember(order) { model.library.alphabet(order) }
    val positions by alphabetFlow.collectAsStateWithLifecycle(emptyMap())
    val shortcuts = preferences.showHistoryShortcut || preferences.showDownloadsShortcut
    SongList(model, TrackSelection(order = order), playingId, bottom, R.string.empty_library, R.string.empty_songs_detail,
        alphabet = positions.takeIf { preferences.alphabet && order != TrackOrder.RECENT }.orEmpty(),
        headerCount = if (shortcuts) 1 else 0) {
        if (shortcuts) item(key = "songs-shortcuts") {
            HomeShortcuts(model, preferences.showHistoryShortcut, preferences.showDownloadsShortcut, onHistory, onDownloads)
        }
    }
}

@Composable
internal fun LibraryScene(
    model: MainViewModel, playingId: String?, bottom: Dp,
    onGroup: (TrackFilter, String, String) -> Unit, onPlaylist: (Long, String) -> Unit,
) {
    var category by rememberSaveable { mutableStateOf(LibraryCategory.ALBUMS) }
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    var editingCategories by rememberSaveable { mutableStateOf(false) }
    var starredPlaylists by rememberSaveable { mutableStateOf(false) }
    val preferences by model.settings.collectAsStateWithLifecycle()
    TopLine(stringResource(R.string.nav_library)) {
        GlyphButton(Glyph.Edit, stringResource(R.string.edit_library_tabs), { editingCategories = true },
            Modifier.testTag("library-edit-tabs"))
    }
    LibraryCategories(preferences.libraryOrder, category) { category = it }

    val header: LazyListScope.() -> Unit = {
        if (category == LibraryCategory.FAVORITES) item(key = "library-sort") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(category.label), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                SortMenu(order, { order = it })
            }
        }
    }

    when (category) {
        LibraryCategory.FAVORITES -> SongList(model, TrackSelection(TrackFilter.FAVORITES, order = order), playingId, bottom,
            R.string.empty_favorites, R.string.empty_favorites_detail, allowPlaylistActions = true, header = header)
        LibraryCategory.PLAYLISTS -> PlaylistsSection(model, bottom, starredPlaylists, { starredPlaylists = it }, onPlaylist)
        LibraryCategory.DOWNLOADS -> DownloadsScene(model, bottom)
        else -> GroupList(model, category.group, bottom, header, onGroup)
    }

    if (editingCategories) EditLibraryCategories(preferences.libraryOrder, { editingCategories = false }) {
        model.setLibraryOrder(it)
        editingCategories = false
    }
}

@Composable
internal fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val accent = LocalDecorativeAccent.current
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (selected) accent.copy(alpha = .22f) else themeCardColor())
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = MaterialTheme.colors.onSurface, style = MaterialTheme.typography.button, maxLines = 1) }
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
        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(LocalDecorativeAccent.current.copy(alpha = .15f))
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
    val groups = remember(group) { model.groups(group) }.collectAsLazyPagingItems()
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        header()
        if (groups.itemCount == 0 && groups.loadState.refresh is LoadState.NotLoading) item {
            EmptyScene(Glyph.Library, stringResource(R.string.empty_library))
        }
        items(groups.itemCount, key = groups.itemKey { "group:" + it.id }) { i ->
            val item = groups[i] ?: return@items
            val name = groupTitle(group, item.id, item.name)
            CollectionRow(if (group == TrackFilter.FOLDER) Glyph.Import else Glyph.Music, name, item.count) {
                onGroup(group, item.id, item.name)
            }
        }
        pageLoadState(groups.loadState.refresh, groups::retry)
    }
}

@Composable
private fun groupTitle(group: TrackFilter, key: String, rawName: String): String = when {
    key == "documents" && group == TrackFilter.FOLDER -> stringResource(R.string.selected_files)
    rawName.isNotBlank() -> rawName
    group == TrackFilter.ALBUM -> stringResource(R.string.unknown_album)
    group == TrackFilter.ARTIST -> stringResource(R.string.unknown_artist)
    else -> stringResource(R.string.unknown_folder)
}

@Composable
internal fun GroupDetailScene(
    model: MainViewModel, group: TrackFilter, key: String, title: String, now: String?, bottom: Dp, onBack: () -> Unit,
) {
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    TopLine(groupTitle(group, key, title), onBack) { SortMenu(order, { order = it }) }
    SongList(model, TrackSelection(group, key, order = order), now, bottom, R.string.empty_library,
        allowPlaylistActions = true)
}

@Composable
internal fun PlaylistDetailScene(
    model: MainViewModel, id: Long, fallbackName: String, now: String?, bottom: Dp, onBack: () -> Unit,
) {
    val playlists by model.playlists.collectAsStateWithLifecycle()
    val playlist = playlists.firstOrNull { it.id == id }
    val title = playlist?.name ?: fallbackName
    var menu by remember { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var pickingSongs by rememberSaveable { mutableStateOf(false) }
    TopLine(title, onBack) {
        GlyphButton(Glyph.Plus, stringResource(R.string.playlist_add_songs), { pickingSongs = true },
            modifier = Modifier.testTag("playlist-add-songs"))
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                if (playlist != null) DropdownMenuItem({
                    menu = false
                    model.setPlaylistStar(id, !playlist.starred)
                }) { Text(stringResource(if (playlist.starred) R.string.unstar_playlist else R.string.star_playlist)) }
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
    if (pickingSongs) PlaylistSongPicker(model, id) { pickingSongs = false }
}

@Composable
private fun PlaylistSongPicker(model: MainViewModel, playlistId: Long, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val songs = remember(query) { model.library.tracks(TrackSelection(query = query)) }.collectAsLazyPagingItems()
    val members by remember(playlistId) { model.library.playlistMembers(playlistId) }.collectAsStateWithLifecycle(emptySet())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.playlist_add_songs)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.playlist_filter_songs)) }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 280.dp).testTag("playlist-song-picker")) {
                    items(songs.itemCount, key = songs.itemKey { it.id }) { index ->
                        val track = songs[index] ?: return@items
                        val included = track.id in members
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(enabled = !included, role = Role.Button) { model.addToPlaylist(playlistId, track) }
                                .testTag("playlist-pick:" + track.id).padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(track.title.ifBlank { stringResource(R.string.unknown_title) },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (track.artist.isNotBlank()) Text(track.artist, style = MaterialTheme.typography.caption,
                                    color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            GlyphIcon(if (included) Glyph.Check else Glyph.Plus,
                                if (included) stringResource(R.string.playlist_included) else null, size = 18.dp)
                        }
                    }
                    if (songs.itemCount == 0 && songs.loadState.refresh is LoadState.NotLoading) item {
                        Text(stringResource(R.string.playlist_no_matching_songs), Modifier.padding(top = 12.dp))
                    }
                    val load = if (songs.loadState.refresh is LoadState.NotLoading) songs.loadState.append else songs.loadState.refresh
                    pageLoadState(load, songs::retry)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("playlist-picker-done")) {
            Text(stringResource(R.string.done))
        } },
    )
}

@Composable
internal fun SongList(
    model: MainViewModel, selection: TrackSelection, playingId: String?, bottom: Dp,
    empty: Int, detail: Int? = null, playlistId: Long? = null, allowPlaylistActions: Boolean = false,
    alphabet: Map<String, Int> = emptyMap(), headerCount: Int = 0,
    header: LazyListScope.() -> Unit = {},
) {
    var requestedRank by rememberSaveable(selection.order) { mutableIntStateOf(-1) }
    var jumpGeneration by rememberSaveable(selection.order) { mutableIntStateOf(0) }
    var jumpPending by rememberSaveable(selection.order) { mutableStateOf(false) }
    val list = rememberSaveable(selection.order, jumpGeneration, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = if (requestedRank < 0) 0 else requestedRank + headerCount)
    }
    // Starting a page at the exact target avoids briefly measuring placeholders
    // at the old viewport, which can send Paging's refresh anchor back there.
    val paged = remember(selection, jumpGeneration) {
        if (requestedRank >= 0) model.library.tracks(selection, requestedRank)
        else model.tracks(selection)
    }
    val songs = paged.collectAsLazyPagingItems()
    LaunchedEffect(jumpGeneration, list, songs, headerCount) {
        if (jumpPending && requestedRank >= 0) {
            val rank = requestedRank
            val request = jumpGeneration
            val count = snapshotFlow { songs.itemCount.takeIf { songs.loadState.refresh is LoadState.NotLoading } }
                .filterNotNull().first()
            // Paging positions exclude the header, and the library may shrink while loading.
            if (count > 0) list.scrollToItem(rank.coerceAtMost(count - 1) + headerCount)
            if (jumpGeneration == request) jumpPending = false
        }
    }
    val favorites by model.favorites.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        val awaitingJump = jumpPending && songs.itemCount == 0 && songs.loadState.refresh is LoadState.Loading
        if (awaitingJump) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        } else {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = bottom + 8.dp),
                modifier = Modifier.fillMaxSize().testTag("song-list").padding(end = if (alphabet.isEmpty()) 0.dp else 30.dp)) {
                header()
                if (songs.itemCount == 0 && songs.loadState.refresh is LoadState.NotLoading) item {
                    EmptyScene(Glyph.Music, stringResource(empty), detail?.let { stringResource(it) })
                }
                items(songs.itemCount, key = songs.itemKey { "track:" + it.id }) { index ->
                    val track = songs[index]
                    if (track == null) {
                        Box(Modifier.fillMaxWidth().height(65.dp))
                        return@items
                    }
                    TrackRow(model, track, track.id in favorites, track.id == playingId, playlistId, allowPlaylistActions) {
                        model.play(track, selection)
                    }
                }
                val load = if (songs.loadState.refresh is LoadState.NotLoading) songs.loadState.append else songs.loadState.refresh
                pageLoadState(load, songs::retry)
            }
        }
        if (alphabet.isNotEmpty()) {
            AlphabetRail(alphabet, { target ->
                // The Room alphabet can reflect a new track before the currently
                // displayed paging snapshot does. Let the new pager resolve its rank.
                requestedRank = target
                jumpPending = true
                jumpGeneration++
            }, Modifier.align(Alignment.CenterEnd).padding(top = 4.dp, bottom = bottom + 8.dp))
        }
    }
}

@Composable
private fun TrackRow(
    model: MainViewModel, track: Track, favored: Boolean, playing: Boolean, playlistId: Long?,
    allowPlaylistActions: Boolean, onPlay: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var playlistPicker by rememberSaveable { mutableStateOf(false) }
    var createPlaylist by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 65.dp)
            .background(if (playing) LocalDecorativeAccent.current.copy(alpha = .18f) else color.background.copy(alpha = 0f))
            .clickable(onClickLabel = stringResource(R.string.play), onClick = onPlay)
            .testTag("track:" + track.id).padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track, model.covers, 46.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(track.title.ifBlank { stringResource(R.string.unknown_title) }, style = MaterialTheme.typography.subtitle1,
                color = color.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val description = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString("  ·  ")
            Text(description.ifBlank { stringResource(R.string.unknown_artist) }, style = MaterialTheme.typography.caption,
                color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (favored) GlyphIcon(Glyph.HeartOn, tint = color.primary, size = 15.dp)
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true },
                modifier = Modifier.testTag("track-menu:" + track.id))
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; model.toggleFavorite(track.id) }) {
                    Text(stringResource(if (favored) R.string.favorite_remove else R.string.favorite_add))
                }
                DropdownMenuItem({ menu = false; model.addToQueue(track, true) }) { Text(stringResource(R.string.play_next)) }
                DropdownMenuItem({ menu = false; model.addToQueue(track, false) }) { Text(stringResource(R.string.add_to_queue)) }
                if (allowPlaylistActions) DropdownMenuItem({ menu = false; playlistPicker = true }) {
                    Text(stringResource(R.string.add_to_playlist))
                }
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

internal val LibraryCategory.label: Int get() = when (this) {
    LibraryCategory.ALBUMS -> R.string.category_albums
    LibraryCategory.ARTISTS -> R.string.category_artists
    LibraryCategory.FOLDERS -> R.string.category_folders
    LibraryCategory.FAVORITES -> R.string.category_favorites
    LibraryCategory.PLAYLISTS -> R.string.category_playlists
    LibraryCategory.DOWNLOADS -> R.string.category_downloads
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
