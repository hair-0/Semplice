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
import androidx.compose.material.Divider
import androidx.compose.material.Checkbox
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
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
import app.semplice.player.library.orderItems
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.data.ListRank
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull

@Composable
internal fun SongsScene(model: MainViewModel, playingId: String?, bottom: Dp, onHistory: () -> Unit, onDownloads: () -> Unit) {
    val count by model.library.count.collectAsStateWithLifecycle(0)
    val preferences by model.settings.collectAsStateWithLifecycle()
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var batchPlaylist by rememberSaveable { mutableStateOf(false) }
    var newPlaylist by rememberSaveable { mutableStateOf(false) }
    var aiTools by rememberSaveable { mutableStateOf(false) }
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    val selection = TrackSelection(order = order)
    val entryIds = remember(selected) { selected.toSet() }
    val closeSelection = { selecting = false; selected = emptyList<String>() }
    BackHandler(selecting, onBack = closeSelection)
    TopLine(if (selecting) stringResource(R.string.selected_count, selected.size) else stringResource(R.string.app_name),
        onBack = closeSelection.takeIf { selecting }, wordmark = !selecting) {
        if (selecting) {
            GlyphButton(Glyph.Plus, stringResource(R.string.add_to_playlist), { batchPlaylist = true },
                Modifier.testTag("batch-add-to-playlist"), enabled = selected.isNotEmpty())
            if (aiEnabled) GlyphButton(Glyph.Lightbulb, stringResource(R.string.ai_tools), { aiTools = true },
                Modifier.testTag("batch-ai-tools"), enabled = selected.isNotEmpty())
        } else {
            Text(pluralStringResource(R.plurals.library_count, count, count),
                style = MaterialTheme.typography.caption, color = supportingColor())
            GlyphButton(Glyph.MultiSelect, stringResource(R.string.select_songs), { selecting = true },
                Modifier.testTag("songs-multiselect"), enabled = count > 0)
            SortMenu(order, { order = it })
        }
    }
    val alphabetFlow = remember(order) { model.library.alphabet(order) }
    val positions by alphabetFlow.collectAsStateWithLifecycle(emptyMap())
    val shortcuts = preferences.showHistoryShortcut || preferences.showDownloadsShortcut
    SongList(model, selection, playingId, bottom, R.string.empty_library, R.string.empty_songs_detail,
        alphabet = positions.takeIf { preferences.alphabet && order != TrackOrder.RECENT && !selecting }.orEmpty(),
        headerCount = if (shortcuts) 1 else 0, selected = entryIds, numberCount = count,
        selectTrack = if (selecting) ({ id -> selected = if (id in entryIds) selected - id else selected + id }) else null) {
        if (shortcuts) item(key = "songs-shortcuts") {
            HomeShortcuts(model, preferences.showHistoryShortcut, preferences.showDownloadsShortcut, onHistory, onDownloads)
        }
    }
    val playlists by model.playlists.collectAsStateWithLifecycle()
    if (batchPlaylist) PlaylistPicker(playlists, { batchPlaylist = false }, { batchPlaylist = false; newPlaylist = true }) { id ->
        batchPlaylist = false
        model.addBatchToPlaylist(id, null, selection, entryIds, closeSelection)
    }
    if (newPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { newPlaylist = false }, onSubmit = {
            newPlaylist = false
            model.addBatchToPlaylist(null, it, selection, entryIds, closeSelection)
        })
    if (aiEnabled && aiTools) AiBatchDialog(model, entryIds) { aiTools = false }
}

@Composable
internal fun LibraryScene(
    model: MainViewModel, playingId: String?, bottom: Dp,
    onGroup: (TrackFilter, String, String) -> Unit, onPlaylist: (Long, String) -> Unit,
) {
    var category by rememberSaveable { mutableStateOf(LibraryCategory.ALBUMS) }
    var editingCategories by rememberSaveable { mutableStateOf(false) }
    var starredPlaylists by rememberSaveable { mutableStateOf(false) }
    var onlineFavorites by rememberSaveable { mutableStateOf(false) }
    val preferences by model.settings.collectAsStateWithLifecycle()
    val visible = preferences.visibleLibraryCategories
    val current = category.takeIf { it in visible } ?: visible.first()
    LaunchedEffect(current) { if (category != current) category = current }
    TopLine(stringResource(R.string.nav_library)) {
        GlyphButton(Glyph.Edit, stringResource(R.string.edit_library_tabs), { editingCategories = true },
            Modifier.testTag("library-edit-tabs"))
    }
    LibraryCategories(visible, current) { category = it }
    when (current) {
        LibraryCategory.FAVORITES -> {
            val scope = if (onlineFavorites) "favorites:online" else TrackSelection(TrackFilter.FAVORITES).scope
            val order = listOrder(model, scope)
            val selection = TrackSelection(TrackFilter.FAVORITES, order = order)
            val online by model.library.onlineFavorites.collectAsStateWithLifecycle(emptyList())
            val ranks = listRanks(model, scope)
            val ordered = remember(online, ranks, order) { orderItems(online, ranks, order, OnlineFavorite::key, OnlineFavorite::title) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                ChoicePill(stringResource(R.string.local_favorites_tab), !onlineFavorites, { onlineFavorites = false })
                ChoicePill(stringResource(R.string.online_favorites_tab), onlineFavorites, { onlineFavorites = true })
                Box(Modifier.weight(1f))
                ListOrderButton(model, scope, order) {
                    if (onlineFavorites) ordered.map { OrderRow(it.key, it.title) }
                    else model.library.queueTracks(selection).map { OrderRow(it.id, it.title) }
                }
            }
            if (onlineFavorites) OnlineFavoritesList(model, ordered, ranks, scope, bottom)
            else SongList(model, selection, playingId, bottom, R.string.empty_favorites, R.string.empty_favorites_detail,
                allowPlaylistActions = true)
        }
        LibraryCategory.PLAYLISTS -> PlaylistsSection(model, bottom, starredPlaylists, { starredPlaylists = it }, onPlaylist)
        LibraryCategory.DOWNLOADS -> DownloadsScene(model, bottom)
        else -> GroupList(model, current.group, bottom, onGroup)
    }

    if (editingCategories) EditLibraryCategories(preferences.libraryOrder, preferences.hiddenLibraryCategories,
        { editingCategories = false }) { order, hidden ->
        if (category in hidden) {
            val index = order.indexOf(category).coerceAtLeast(0)
            category = (order.drop(index + 1) + order.take(index)).first { it !in hidden }
        }
        model.setLibraryOrder(order, hidden)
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
        GlassMenu(open, { open = false }) {
            TrackOrder.entries.filterNot { it == TrackOrder.CUSTOM }.forEach { item ->
                DropdownMenuItem(onClick = { onSort(item); open = false }) {
                    Text(stringResource(item.label), Modifier.weight(1f))
                    if (item == order) GlyphIcon(Glyph.Check, tint = MaterialTheme.colors.primary)
                }
            }
        }
    }
}

@Composable
private fun CollectionRow(glyph: Glyph, name: String, count: Int, pinned: Boolean, pin: () -> Unit, onClick: () -> Unit) {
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
        if (pinned) GlyphIcon(Glyph.StarOn, tint = LocalDecorativeAccent.current, size = 15.dp)
        PinOnlyMenu(pinned, pin)
    }
    Divider(Modifier.padding(start = 72.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
}

@Composable
private fun GroupList(
    model: MainViewModel, group: TrackFilter, bottom: Dp, onGroup: (TrackFilter, String, String) -> Unit,
) {
    val scope = "groups:${group.name}"
    val groups by model.groups(group).collectAsStateWithLifecycle()
    val ranks = listRanks(model, scope)
    val order = listOrder(model, scope)
    val sorted = remember(groups, ranks, order) { orderItems(groups, ranks, order, { it.id }, { it.name }) }
    val names = sorted.associate { it.id to groupTitle(group, it.id, it.name) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sort), Modifier.weight(1f), color = supportingColor())
        ListOrderButton(model, scope, order) { sorted.map { OrderRow(it.id, names.getValue(it.id)) } }
    }
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        if (sorted.isEmpty()) item { EmptyScene(Glyph.Library, stringResource(R.string.empty_library)) }
        items(sorted, key = { it.id }) { item ->
            CollectionRow(if (group == TrackFilter.FOLDER) Glyph.Import else Glyph.Music, names.getValue(item.id),
                item.count, ranks[item.id]?.pinned == true, { model.togglePin(scope, item.id) }) {
                onGroup(group, item.id, item.name)
            }
        }
    }
}

@Composable
internal fun PinOnlyMenu(pinned: Boolean, onPin: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyph.More, stringResource(R.string.more), { show = true })
        GlassMenu(show, { show = false }) { PinMenuItem(pinned) { show = false; onPin() } }
    }
}

@Composable
private fun OnlineFavoritesList(model: MainViewModel, entries: List<OnlineFavorite>, ranks: Map<String, ListRank>,
    scope: String, bottom: Dp) {
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        if (entries.isEmpty()) item { EmptyScene(Glyph.Heart, stringResource(R.string.empty_favorites)) }
        items(entries, key = { it.key }) { row ->
            var menu by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable { model.playOnlineFavorite(row) }
                .padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(row.artist.ifBlank { stringResource(if (row.provider == "netease") R.string.netease_search else R.string.bili_name) },
                        color = supportingColor(), style = MaterialTheme.typography.caption)
                }
                if (ranks[row.key]?.pinned == true) GlyphIcon(Glyph.StarOn, size = 15.dp)
                Box {
                    GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
                    GlassMenu(menu, { menu = false }) {
                        PinMenuItem(ranks[row.key]?.pinned == true) { menu = false; model.togglePin(scope, row.key) }
                        DropdownMenuItem({ menu = false; model.removeOnlineFavorite(row) }) {
                            Text(stringResource(R.string.favorite_remove))
                        }
                    }
                }
            }
        }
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
    val scope = TrackSelection(group, key).scope
    val order = listOrder(model, scope)
    val selection = TrackSelection(group, key, order = order)
    TopLine(groupTitle(group, key, title), onBack) {
        ListOrderButton(model, scope, order) { model.library.queueTracks(selection).map { OrderRow(it.id, it.title) } }
    }
    SongList(model, selection, now, bottom, R.string.empty_library,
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
    val scope = TrackSelection(TrackFilter.PLAYLIST, id.toString()).scope
    val order = listOrder(model, scope, TrackOrder.CUSTOM)
    val selection = TrackSelection(TrackFilter.PLAYLIST, id.toString(), order = order)
    val chooseCover = coverPicker(model, playlistCoverId(id))
    TopLine(title, onBack) {
        ListOrderButton(model, scope, order) { model.library.queueTracks(selection).map { OrderRow(it.id, it.title) } }
        GlyphButton(Glyph.Plus, stringResource(R.string.playlist_add_songs), { pickingSongs = true },
            modifier = Modifier.testTag("playlist-add-songs"))
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) {
                if (playlist != null) DropdownMenuItem({
                    menu = false
                    model.setPlaylistStar(id, !playlist.starred)
                }) { Text(stringResource(if (playlist.starred) R.string.unstar_playlist else R.string.star_playlist)) }
                DropdownMenuItem({ menu = false; chooseCover() }) { Text(stringResource(R.string.cover_change)) }
                DropdownMenuItem({ menu = false; model.changeCover(playlistCoverId(id), null) }) {
                    Text(stringResource(R.string.cover_reset))
                }
                DropdownMenuItem({ menu = false; showRename = true }) { Text(stringResource(R.string.rename_playlist)) }
                DropdownMenuItem({ menu = false; confirmDelete = true }) { Text(stringResource(R.string.delete_playlist)) }
            }
        }
    }
    SongList(model, selection, now, bottom, R.string.empty_playlist,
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
    GlassAlert(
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
    selected: Set<String> = emptySet(), selectTrack: ((String) -> Unit)? = null, numberCount: Int? = null,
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
    val ranks = if (selection.scope.isNotBlank()) listRanks(model, selection.scope) else emptyMap()
    val measurer = rememberTextMeasurer()
    val numberStyle = MaterialTheme.typography.caption.copy(fontFeatureSettings = "tnum")
    val density = LocalDensity.current
    val digits = (numberCount ?: 1).toString().length.coerceAtLeast(1)
    val numberWidth = remember(measurer, numberStyle, density, digits) {
        with(density) { measurer.measure("8".repeat(digits), numberStyle).size.width.toDp() + 6.dp }
    }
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
                    TrackRow(model, track, track.id in favorites, track.id == playingId, playlistId, allowPlaylistActions,
                        selection.scope, ranks[track.id]?.pinned == true, track.id in selected, selectTrack != null,
                        if (numberCount == null) null else index + 1, numberWidth) {
                        if (selectTrack != null) selectTrack(track.id) else model.play(track, selection)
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
    allowPlaylistActions: Boolean, scope: String, pinned: Boolean, checked: Boolean, selecting: Boolean,
    number: Int?, numberWidth: Dp, onPlay: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var playlistPicker by rememberSaveable { mutableStateOf(false) }
    var createPlaylist by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colors
    val chooseCover = coverPicker(model, track.id)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 65.dp)
            .background(if (playing || checked) LocalDecorativeAccent.current.copy(alpha = .18f) else color.background.copy(alpha = 0f))
            .clickable(onClickLabel = stringResource(if (selecting) R.string.select_songs else R.string.play), onClick = onPlay)
            .testTag("track:" + track.id).padding(start = 20.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Text(number.toString(),
            Modifier.width(numberWidth).padding(end = 5.dp).testTag("song-number:" + track.id),
            color = supportingColor(), style = MaterialTheme.typography.caption.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.End, maxLines = 1)
        Artwork(track, model.covers, if (number == null) 46.dp else 38.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            Text(track.title.ifBlank { stringResource(R.string.unknown_title) }, style = MaterialTheme.typography.subtitle1,
                color = color.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val description = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString("  ·  ")
            Text(description.ifBlank { stringResource(R.string.unknown_artist) }, style = MaterialTheme.typography.caption,
                color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (pinned) GlyphIcon(Glyph.StarOn, tint = LocalDecorativeAccent.current, size = 15.dp)
        if (favored) GlyphIcon(Glyph.HeartOn, tint = favoriteInk(), size = 16.dp)
        if (selecting) Checkbox(checked, { onPlay() }, Modifier.testTag("select-track:" + track.id))
        else Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true },
                modifier = Modifier.testTag("track-menu:" + track.id))
            GlassMenu(menu, { menu = false }) {
                if (scope.isNotBlank()) PinMenuItem(pinned) { menu = false; model.togglePin(scope, track.id) }
                DropdownMenuItem({ menu = false; chooseCover() }) { Text(stringResource(R.string.cover_change)) }
                DropdownMenuItem({ menu = false; model.changeCover(track.id, null) }) { Text(stringResource(R.string.cover_reset)) }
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
    GlassAlert(onDismissRequest = onClose,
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
internal val TrackOrder.label: Int get() = when (this) {
    TrackOrder.TITLE -> R.string.sort_title
    TrackOrder.ARTIST -> R.string.sort_artist
    TrackOrder.RECENT -> R.string.sort_recent
    TrackOrder.CUSTOM -> R.string.sort_custom
}
