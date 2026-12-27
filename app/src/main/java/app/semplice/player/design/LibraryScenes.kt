package app.semplice.player.design

import androidx.compose.foundation.layout.aspectRatio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.material.Checkbox
import androidx.activity.compose.BackHandler
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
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
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.data.ListRank
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
internal fun SongsScene(model: MainViewModel, playingId: String?, bottom: Dp, onHistory: () -> Unit, onDownloads: () -> Unit, onFolders: () -> Unit = {},
    locateId: String? = null, onLocated: () -> Unit = {}) {
    val preferences by model.settings.collectAsStateWithLifecycle()
    var order by rememberSaveable { mutableStateOf(TrackOrder.TITLE) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    // Large selections belong to the live screen. Do not put thousands of IDs into a saved-state Binder transaction.
    var selected by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<List<String>, ArrayList<String>>(
        save = { if (it.sumOf(String::length) <= 24_000) ArrayList(it) else arrayListOf() },
        restore = { it },
    )) { mutableStateOf(emptyList<String>()) }
    var selectMatching by remember { mutableStateOf(false) }
    var batchPlaylist by rememberSaveable { mutableStateOf(false) }
    var newPlaylist by rememberSaveable { mutableStateOf(false) }
    var aiTools by rememberSaveable { mutableStateOf(false) }
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    var filtering by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var titleLanguages by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var mainLanguages by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var subLanguages by rememberSaveable { mutableStateOf(emptyList<String>()) }
    fun clearFilters() {
        query = ""; favoritesOnly = false
        titleLanguages = emptyList(); mainLanguages = emptyList(); subLanguages = emptyList()
    }
    val selection = TrackSelection(filter = if (favoritesOnly) TrackFilter.FAVORITES else TrackFilter.ALL, query = query, order = order,
        titleLanguages = titleLanguages, mainLanguages = mainLanguages, subLanguages = subLanguages)
    var count by remember(selection) { mutableIntStateOf(0) }
    var pendingRank by remember { mutableIntStateOf(-1) }
    var pendingId by remember { mutableStateOf<String?>(null) }
    var clearForLocate by remember { mutableStateOf(false) }
    LaunchedEffect(locateId, selection) {
        val id = locateId ?: return@LaunchedEffect
        val rank = model.library.rankOf(id, selection)
        if (rank >= 0) { pendingRank = rank; pendingId = id; onLocated() }
        else if (query.isNotBlank() || favoritesOnly || selection.byLanguage) clearForLocate = true
        else { model.showMessage(R.string.metadata_no_track); onLocated() }
    }
    if (clearForLocate) ConfirmDialog(stringResource(R.string.locate_song), stringResource(R.string.locate_clear),
        { clearForLocate = false; onLocated() }, { clearForLocate = false; clearFilters() }, R.string.locate_song)
    val entryIds = remember(selected) { selected.toSet() }
    LaunchedEffect(selection, selecting, selectMatching) {
        if (selecting && selectMatching) {
            try { selected = model.library.selectionIds(selection) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.metadata_no_track) }
            finally { selectMatching = false }
        }
    }
    val closeSelection = { selecting = false; selectMatching = false; selected = emptyList<String>() }
    val listStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val closeSearch = {
        filtering = false; clearFilters()
        listStates.removeState("search")
    }
    BackHandler(filtering && !selecting, onBack = closeSearch)
    BackHandler(selecting, onBack = closeSelection)
    TopLine(if (selecting) stringResource(R.string.selected_count, selected.size) else stringResource(R.string.app_name),
        onBack = closeSelection.takeIf { selecting }, wordmark = !selecting) {
        if (selecting) {
            val all = count > 0 && selected.size == count
            SmallAction({ if (all) selected = emptyList() else selectMatching = true },
                Modifier.testTag("songs-select-all"), enabled = count > 0 && !selectMatching) {
                Text(stringResource(if (all) R.string.language_deselect_all else R.string.language_select_all))
            }
            GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.add_to_playlist), { batchPlaylist = true },
                Modifier.testTag("batch-add-to-playlist"), enabled = selected.isNotEmpty())
            if (aiEnabled) GlyphButton(Glyph.AudioAI, stringResource(R.string.ai_tools), { aiTools = true },
                Modifier.testTag("batch-ai-tools"), enabled = selected.isNotEmpty())
        } else {
            GlyphButton(Glyph.MultiSelect, stringResource(R.string.select_songs), { selecting = true },
                Modifier.testTag("songs-multiselect"), enabled = count > 0)
        }
    }
    if (filtering && !selecting) {
        val focus = remember { FocusRequester() }
        OutlinedTextField(query, { query = it.take(250) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus).testTag("songs-search-input"),
            singleLine = true, label = { Text(stringResource(R.string.local_search_hint)) },
            leadingIcon = { GlyphIcon(Glyph.Search) },
            trailingIcon = { GlyphButton(Glyph.Close, stringResource(R.string.clear_search), closeSearch) })
        SwitchRow(stringResource(R.string.filter_favorites), null, favoritesOnly, true, "songs-favorites-filter") { favoritesOnly = it }
        LanguageFilterButton(titleLanguages, mainLanguages, subLanguages) { titles, main, sub ->
            titleLanguages = titles; mainLanguages = main; subLanguages = sub
            selected = emptyList()
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    val alphabetFlow = remember(order) { model.library.alphabet(order) }
    val positions by alphabetFlow.collectAsStateWithLifecycle(emptyMap())
    val showBanner = preferences.visual.banner.visible && !filtering && !selecting
    val shortcuts = preferences.showHistoryShortcut || preferences.showDownloadsShortcut
    listStates.SaveableStateProvider(if (filtering) "search" else "library") {
        SongList(model, selection, playingId, bottom, if (filtering) R.string.local_search_empty else R.string.empty_library,
            if (filtering) null else R.string.empty_songs_detail,
            alphabet = positions.takeIf { preferences.alphabet && order != TrackOrder.RECENT && !selecting && !filtering }.orEmpty(),
            allowPlaylistActions = true, locateRank = pendingRank, locateSongId = pendingId,
            finishLocate = { pendingRank = -1; pendingId = null }, headerCount = songHeaders(shortcuts, showBanner), selected = entryIds, onCount = { count = it },
            selectTrack = if (selecting) ({ id -> selected = if (id in entryIds) selected - id else selected + id }) else null) { total ->
            if (shortcuts) item(key = "songs-shortcuts") {
                HomeShortcuts(model, preferences.showHistoryShortcut, preferences.showDownloadsShortcut, onHistory, onDownloads)
            }
            if (showBanner) item(key = "pixel-world") {
                PixelRibbon(preferences.visual.banner, model, Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
            }
            item(key = "song-list-heading") {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp)) {
                    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale * preferences.fontPercent / 100f
                    val title = stringResource(R.string.song_list_heading)
                    val counter = if (total == null) "…" else pluralStringResource(R.plurals.library_count, total, total)
                    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                    val desired = measurer.measure(title, MaterialTheme.typography.subtitle2).size.width +
                        measurer.measure(counter, MaterialTheme.typography.caption).size.width
                    var overflow by remember(title, counter, scale, maxWidth) { mutableStateOf(false) }
                    val split = overflow || maxWidth < 156.dp + with(androidx.compose.ui.platform.LocalDensity.current) { desired.toDp() }
                    Column {
                        if (split) Text(title, style = MaterialTheme.typography.subtitle2)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (!split) Text(title, Modifier.weight(1f).padding(end = 6.dp), style = MaterialTheme.typography.subtitle2,
                                maxLines = 1, onTextLayout = { if (it.hasVisualOverflow) overflow = true })
                            Box((if (split) Modifier.weight(1f) else Modifier).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onFolders)
                                .testTag("songs-folders"), contentAlignment = Alignment.Center) {
                                Text(counter, Modifier.testTag("song-list-total"), style = MaterialTheme.typography.caption, color = supportingColor())
                            }
                            val locate = LocalLocateSong.current
                            GlyphButton(Glyph.Locate, stringResource(R.string.locate_song), { playingId?.let(locate) },
                                Modifier.testTag("songs-locate"), enabled = playingId != null && !playingId.startsWith("plugin:"))
                            GlyphButton(Glyph.Search, stringResource(R.string.nav_search), { if (filtering) closeSearch() else filtering = true },
                                Modifier.testTag("songs-search"), enabled = !selecting)
                            SortMenu(order) { order = it }
                        }
                        Divider()
                    }
                }
            }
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
    if (aiEnabled && aiTools) extensionPanels.AiBatchDialog(model, entryIds) { aiTools = false }
}

@Composable
internal fun LibraryScene(
    model: MainViewModel, playingId: String?, bottom: Dp,
    category: LibraryCategory?, onCategory: (LibraryCategory) -> Unit,
    onGroup: (TrackFilter, String, String) -> Unit, onPlaylist: (Long, String) -> Unit,
) {
    var editingCategories by rememberSaveable { mutableStateOf(false) }
    var starredPlaylists by rememberSaveable { mutableStateOf(false) }
    var onlineFavorites by rememberSaveable { mutableStateOf(false) }
    val preferences by model.settings.collectAsStateWithLifecycle()
    val visible = preferences.visibleLibraryCategories
    val current = (category ?: preferences.defaultLibrary).takeIf { it in visible } ?: visible.first()
    if (editingCategories) {
        EditLibraryCategories(preferences.libraryOrder, preferences.hiddenLibraryCategories, preferences.defaultLibrary, bottom,
            { editingCategories = false }) { order, hidden, preferred ->
            model.setLibraryOrder(order, hidden, preferred)
            onCategory(preferred)
            editingCategories = false
        }
        return
    }
    val grid = current.name in preferences.visual.gridLibrary
    TopLine(stringResource(R.string.nav_library)) {
        GlyphButton(if (grid) Glyph.ListView else Glyph.Grid, stringResource(if (grid) R.string.show_list else R.string.show_grid), {
            model.editVisual { style -> style.copy(gridLibrary = if (grid) style.gridLibrary - current.name else style.gridLibrary + current.name) }
        })
        GlyphButton(Glyph.Edit, stringResource(R.string.edit_library_tabs), { editingCategories = true },
            Modifier.testTag("library-edit-tabs"))
    }
    LibraryCategories(visible, current, onCategory)
    val sections = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    sections.SaveableStateProvider(current.name + ":" + grid) {
        androidx.compose.runtime.CompositionLocalProvider(LocalCollectionGrid provides grid,
            LocalLibraryZoom provides LibraryZoomTarget(model, current.name + if (grid) ":grid" else ":list")) { when (current) {
            LibraryCategory.FAVORITES -> {
                val scope = if (onlineFavorites) "favorites:online" else TrackSelection(TrackFilter.FAVORITES).scope
                val order = trackListOrder(model, scope) ?: return@CompositionLocalProvider
                val selection = TrackSelection(TrackFilter.FAVORITES, order = order)
                val online by model.library.onlineFavorites.collectAsStateWithLifecycle(emptyList())
                val ranks = listRanks(model, scope)
                val ordered = rememberCollectionOrder(if (onlineFavorites) online else emptyList(), ranks, order,
                    OnlineFavorite::key, OnlineFavorite::title)
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp)
                    .selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                    PlaylistTab(stringResource(R.string.local_favorites_tab), !onlineFavorites,
                        Modifier.weight(1f).testTag("favorite-local-tab")) { onlineFavorites = false }
                    PlaylistTab(stringResource(R.string.online_favorites_tab), onlineFavorites,
                        Modifier.weight(1f).testTag("favorite-online-tab")) { onlineFavorites = true }
                    ListOrderButton(model, scope, order) {
                        if (onlineFavorites) ordered.entries.map { OrderRow(it.key, it.title) }
                        else model.library.queueTracks(selection).map { OrderRow(it.id, it.title) }
                    }
                }
                if (onlineFavorites) OnlineFavoritesList(model, ordered.entries, ranks, scope, bottom, ordered.alphabet)
                else SongList(model, selection, playingId, bottom, R.string.empty_favorites, R.string.empty_favorites_detail,
                    allowPlaylistActions = true)
            }
            LibraryCategory.PLAYLISTS -> CollectionTabs(model, bottom) {
                PlaylistsSection(model, bottom, starredPlaylists, { starredPlaylists = it }, onPlaylist)
            }
            LibraryCategory.DOWNLOADS -> DownloadsScene(model, bottom)
            else -> GroupList(model, current.group, bottom, onGroup)
        } }
    }
}

@Composable
internal fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val accent = LocalDecorativeAccent.current
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .then(if (selected) Modifier.background(accent) else Modifier.glassMaterial(shape,
                app.semplice.player.data.SurfaceMaterial.LIQUID, .65f, LocalWallpaperLayers.current))
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) androidx.compose.ui.graphics.Color(if (accent.luminance() > .4f) 0xff121212 else 0xffffffff) else MaterialTheme.colors.onSurface, style = MaterialTheme.typography.button, maxLines = 1) }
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
private fun CollectionRow(name: String, count: Int, pinned: Boolean, thumbnail: @Composable () -> Unit,
    pin: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val metrics = LocalCollectionMetrics.current
    if (LocalCollectionGrid.current) {
        Column(Modifier.fillMaxWidth().rowActions(active = menu, open = onClick) { menu = true }.padding(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                thumbnail()
                Box(Modifier.weight(1f))
                if (pinned) GlyphIcon(Glyph.Pin, size = 15.dp)
                Box {
                    GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
                    GlassMenu(menu, { menu = false }) { PinMenuItem(pinned) { menu = false; pin() } }
                }
            }
            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(R.plurals.track_count, count, count), style = MaterialTheme.typography.caption)
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = metrics.height.dp).rowActions(active = menu, open = onClick) { menu = true }
            .padding(horizontal = 20.dp, vertical = metrics.inset), verticalAlignment = Alignment.CenterVertically,
    ) {
        thumbnail()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(name, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(R.plurals.track_count, count, count),
                style = MaterialTheme.typography.caption, color = supportingColor())
        }
        if (pinned) GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 15.dp)
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) { PinMenuItem(pinned) { menu = false; pin() } }
        }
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
    val (sorted, sections) = rememberCollectionOrder(groups, ranks, order, { it.id }, { it.name })
    val names = sorted.associate { it.id to groupTitle(group, it.id, it.name) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sort), Modifier.weight(1f), color = supportingColor())
        ListOrderButton(model, scope, order) { sorted.map { OrderRow(it.id, names.getValue(it.id)) } }
    }
    val albums = group == TrackFilter.ALBUM
    LibraryItems(sorted, bottom, { it.id }, alphabet = sections, albumTiles = albums || group == TrackFilter.ARTIST,
        empty = { EmptyScene(Glyph.Library, stringResource(R.string.empty_library)) }) { item ->
        if (group == TrackFilter.ARTIST) {
            ArtistRow(model, item.id, names.getValue(item.id), item.sampleTrackId, item.count, ranks[item.id]?.pinned == true,
                { model.togglePin(scope, item.id) }) { onGroup(group, item.id, item.name) }
            return@LibraryItems
        }
        if (albums && LocalCollectionGrid.current) {
            val track by remember(item.sampleTrackId) { model.library.observeTrack(item.sampleTrackId) }
                .collectAsStateWithLifecycle(null)
            AlbumTile(model, track, names.getValue(item.id), item.count, ranks[item.id]?.pinned == true,
                { model.togglePin(scope, item.id) }) { onGroup(group, item.id, item.name) }
            return@LibraryItems
        }
        CollectionRow(names.getValue(item.id), item.count, ranks[item.id]?.pinned == true, thumbnail = {
            if (group == TrackFilter.ALBUM) {
                val track by remember(item.sampleTrackId) { model.library.observeTrack(item.sampleTrackId) }
                    .collectAsStateWithLifecycle(null)
                Artwork(track, model.covers, (LocalCollectionMetrics.current.cover + 2f).dp)
            } else {
                Box(Modifier.size((LocalCollectionMetrics.current.cover + 2f).dp), contentAlignment = Alignment.Center) {
                    GlyphIcon(if (group == TrackFilter.FOLDER) Glyph.Folder else Glyph.Artist, tint = LocalDecorativeAccent.current)
                }
            }
        }, pin = { model.togglePin(scope, item.id) }) { onGroup(group, item.id, item.name) }
    }
}

@Composable
private fun OnlineFavoritesList(model: MainViewModel, entries: List<OnlineFavorite>, ranks: Map<String, ListRank>,
    scope: String, bottom: Dp, sections: Map<String, Int>) {
    LibraryItems(entries, bottom, { it.key }, alphabet = sections,
        empty = { EmptyScene(Glyph.Heart, stringResource(R.string.empty_favorites)) }) { row ->
            var menu by remember { mutableStateOf(false) }
            val metrics = LocalCollectionMetrics.current
            val tile = LocalCollectionGrid.current
            Column {
            if (tile) SearchArtwork(model, row.artwork,
                Modifier.fillMaxWidth().aspectRatio(1f).clickable { model.playOnlineFavorite(row) })
            Row(Modifier.fillMaxWidth().heightIn(min = if (tile) 48.dp else metrics.height.dp).clickable { model.playOnlineFavorite(row) }
                .padding(start = if (tile) 0.dp else 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!tile) SearchArtwork(model, row.artwork, Modifier.size((metrics.cover + 2f).dp))
                Column(Modifier.weight(1f).padding(start = if (tile) 4.dp else 12.dp)) {
                    Text(row.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(row.artist.ifBlank { stringResource(R.string.bili_name) },
                        color = supportingColor(), style = MaterialTheme.typography.caption)
                }
                if (ranks[row.key]?.pinned == true) GlyphIcon(Glyph.Pin, size = 15.dp)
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
private fun trackListOrder(model: MainViewModel, scope: String, fallback: TrackOrder = TrackOrder.TITLE): TrackOrder? =
    androidx.compose.runtime.key(scope) {
        // A null emission from Room means no custom order. An initial null here
        // means Room has not answered yet. Don't restore a list under the wrong sort.
        val order by remember(model, scope, fallback) {
            model.library.mode(scope).map { mode ->
                TrackOrder.entries.firstOrNull { it.name == mode?.order } ?: fallback
            }.catch { emit(fallback) }
        }.collectAsStateWithLifecycle(null)
        order
    }

@Composable
internal fun GroupDetailScene(
    model: MainViewModel, group: TrackFilter, key: String, title: String, now: String?, bottom: Dp, onBack: () -> Unit,
) {
    val scope = TrackSelection(group, key).scope
    val order = trackListOrder(model, scope) ?: return
    val selection = TrackSelection(group, key, order = order)
    TopLine(groupTitle(group, key, title), onBack) {
        if (LocalStyleSettings.current.infoEnabled && group in setOf(TrackFilter.ALBUM, TrackFilter.ARTIST) && title.isNotBlank()) {
            val routes = LocalInfoRoutes.current
            GlyphButton(Glyph.ArchiveMusic, stringResource(R.string.info_title), {
                routes.open(InfoRoute(group.name, key, title))
            }, Modifier.testTag("group-open-info"))
        }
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
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var copying by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(false) }
    val picked = remember(selected) { selected.toSet() }
    val closeSelection = { selecting = false; selected = emptyList<String>() }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val closeSearch = {
        searching = false
        query = ""
        holder.removeState("filtered")
    }
    BackHandler(searching && !selecting, onBack = closeSearch)
    BackHandler(selecting, onBack = closeSelection)
    val actions = rememberCoroutineScope()
    val scope = TrackSelection(TrackFilter.PLAYLIST, id.toString()).scope
    val order = trackListOrder(model, scope, TrackOrder.CUSTOM) ?: return
    val selection = TrackSelection(TrackFilter.PLAYLIST, id.toString(), query = query, order = order)
    val chooseCover = coverPicker(model, playlistCoverId(id))
    val toolbar = when {
        selecting -> stringResource(R.string.selected_count, picked.size)
        collapsed || searching -> title
        else -> stringResource(R.string.playlist_details)
    }
    TopLine(toolbar, if (selecting) closeSelection else if (searching) closeSearch else onBack) {
        if (selecting) {
            GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.add_to_playlist), { copying = true },
                Modifier.testTag("playlist-batch-add"), enabled = picked.isNotEmpty() && !working)
            GlyphButton(Glyph.PlaylistRemove, stringResource(R.string.remove_from_playlist), { removing = true },
                Modifier.testTag("playlist-batch-remove"), enabled = picked.isNotEmpty() && !working)
            return@TopLine
        }
        GlyphButton(Glyph.Search, stringResource(R.string.nav_search), { if (searching) closeSearch() else searching = true },
            Modifier.testTag("playlist-search"))
        GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.playlist_add_songs), { pickingSongs = true },
            modifier = Modifier.testTag("playlist-add-songs"))
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; selecting = true }) { Text(stringResource(R.string.select_songs)) }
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
    if (searching) {
        val focus = remember { FocusRequester() }
        OutlinedTextField(query, { query = it.take(250) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus).testTag("playlist-search-input"),
            singleLine = true, enabled = !selecting, label = { Text(stringResource(R.string.search_playlist)) },
            trailingIcon = { GlyphButton(Glyph.Close, stringResource(R.string.clear_search), closeSearch, enabled = !selecting) })
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    holder.SaveableStateProvider(if (searching) "filtered" else "all") {
        SongList(model, selection, now, bottom, if (searching) R.string.playlist_no_matching_songs else R.string.empty_playlist,
            playlistId = id, allowPlaylistActions = true, headerCount = if (searching) 1 else 2, selected = picked,
            onScrolled = { collapsed = it },
            selectTrack = if (!selecting) null else ({ song -> selected = if (song in picked) selected - song else selected + song })) {
            if (!searching) item(key = "playlist-hero") { PlaylistHero(model, id, title, playlist, chooseCover) }
            item(key = "playlist-actions") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val enabled = (playlist?.count ?: 0) > 0 && !selecting
                    PillAction({ model.playCollection(selection, false) }, Modifier.weight(1f).testTag("playlist-play-all"), enabled) {
                        GlyphIcon(Glyph.Play, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.playlist_play_all), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlyphButton(Glyph.Shuffle, stringResource(R.string.shuffle), { model.playCollection(selection, true) },
                        Modifier.testTag("playlist-shuffle"), enabled = enabled)
                    GlyphButton(Glyph.MultiSelect, stringResource(R.string.select_songs), { selecting = true },
                        Modifier.testTag("playlist-multiselect"), enabled = enabled)
                    ListOrderButton(model, scope, order) {
                        // Reordering a filtered view must never drop the hidden rows.
                        model.library.queueTracks(selection.copy(query = "")).map { OrderRow(it.id, it.title) }
                    }
                }
            }
        }
    }
    if (copying) PlaylistPicker(playlists.filterNot { it.id == id }, { copying = false }, { copying = false; creating = true }) { target ->
        copying = false
        model.addBatchToPlaylist(target, null, selection, picked, closeSelection)
    }
    if (creating) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { creating = false }, onSubmit = {
            creating = false
            model.addBatchToPlaylist(null, it, selection, picked, closeSelection)
        })
    if (removing) ConfirmDialog(stringResource(R.string.remove_from_playlist), pluralStringResource(R.plurals.playlist_remove_batch, picked.size, picked.size),
        onClose = { removing = false }, confirm = {
            removing = false
            working = true
            val targets = picked
            actions.launch {
                try {
                    model.library.removePlaylistMembers(id, targets)
                    closeSelection()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.showMessage(R.string.action_failed) }
                finally { working = false }
            }
        })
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
                    label = { Text(stringResource(R.string.playlist_filter_songs)) }, singleLine = true, visualTransformation = scriptInput())
                TrackedColumn(Modifier.heightIn(max = 280.dp).testTag("playlist-song-picker")) {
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
                                Text(songTitle(track.id, track.title).ifBlank { stringResource(R.string.unknown_title) },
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
        confirmButton = { SmallAction(onClick = onClose, modifier = Modifier.testTag("playlist-picker-done")) {
            Text(stringResource(R.string.done))
        } },
    )
}

// Only an in-flight jump overrides the saved viewport. After a rail jump users
// can scroll many pages before leaving the screen or opening search.
internal fun songPageOffset(firstVisible: Int, headers: Int, pendingRank: Int?, root: Boolean): Int? {
    if (pendingRank != null && pendingRank >= 0) return pendingRank
    val rank = (firstVisible - headers).coerceAtLeast(0)
    return rank.takeUnless { root && it == 0 }
}

internal fun LazyListState.waitForSongPage(refresh: LoadState, count: Int, jumping: Boolean): Boolean =
    count == 0 && refresh is LoadState.Loading &&
        (jumping || firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0)

@Composable
internal fun SongList(
    model: MainViewModel, selection: TrackSelection, playingId: String?, bottom: Dp,
    empty: Int, detail: Int? = null, playlistId: Long? = null, allowPlaylistActions: Boolean = false,
    alphabet: Map<String, Int> = emptyMap(), headerCount: Int = 0,
    selected: Set<String> = emptySet(), selectTrack: ((String) -> Unit)? = null, onCount: ((Int) -> Unit)? = null,
    locateRank: Int = -1, locateSongId: String? = null, finishLocate: () -> Unit = {},
    onScrolled: ((Boolean) -> Unit)? = null,
    header: LazyListScope.(Int?) -> Unit = {},
) {
    val settings = LocalStyleSettings.current
    val numbered = onCount != null
    val libraryIndex = !numbered && settings.alphabet && selection.order == TrackOrder.TITLE &&
        selection.query.isBlank() && selectTrack == null
    val letters = if (libraryIndex) {
        val buckets by remember(selection) { model.library.collectionAlphabet(selection) }
            .collectAsStateWithLifecycle(emptyMap())
        buckets
    } else alphabet
    var requestedRank by rememberSaveable(selection) { mutableIntStateOf(-1) }
    var requestedId by rememberSaveable(selection) { mutableStateOf<String?>(null) }
    var jumpGeneration by rememberSaveable(selection) { mutableIntStateOf(0) }
    var jumpPending by rememberSaveable(selection) { mutableStateOf(false) }
    fun jump(rank: Int, id: String?) {
        requestedRank = rank
        requestedId = id
        jumpPending = true
        jumpGeneration++
    }
    LaunchedEffect(locateRank, locateSongId) { if (locateRank >= 0) {
        jump(locateRank, locateSongId)
        finishLocate()
    } }
    val list = rememberSaveable(selection, jumpGeneration, saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = if (requestedRank < 0) 0 else requestedRank + headerCount)
    }
    val centering = rememberCenterRow(list, bottom)
    if (onScrolled != null) LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex > 0 }.collect { onScrolled(it) }
    }
    // Starting a page at the exact target avoids briefly measuring placeholders
    // at the old viewport, which can send Paging's refresh anchor back there.
    val paged = remember(selection, list) {
        val offset = songPageOffset(list.firstVisibleItemIndex, headerCount, requestedRank.takeIf { jumpPending }, numbered)
        // A numbered search also needs placeholders. Room then exposes the full filtered total
        // in the very same snapshot as its first page, including results beyond the page limit.
        when {
            offset != null -> model.library.tracks(selection, offset)
            numbered && !selection.indexed -> model.library.tracks(selection, 0)
            else -> model.tracks(selection)
        }
    }
    val songs = paged.collectAsLazyPagingItems()
    val ready = songs.loadState.refresh is LoadState.NotLoading
    val total = songs.itemCount.takeIf { ready || it > 0 }
    LaunchedEffect(songs, total) { onCount?.invoke(total ?: 0) }
    LaunchedEffect(jumpGeneration, list, songs, headerCount, centering, ready) {
        if (ready && jumpPending && requestedRank >= 0) {
            val rank = requestedRank
            val request = jumpGeneration
            val count = songs.itemCount
            // Paging positions exclude the header, and the library may shrink while loading.
            val id = requestedId
            if (count > 0) {
                val target = rank.coerceAtMost(count - 1) + headerCount
                // A drag superseding this scroll should retire the request. An
                // effect restart (e.g. refresh) still cancels the parent and retries.
                launch {
                    if (id == null) list.scrollToItem(target) else centering.center(target, "track:$id")
                }.join()
            }
            if (jumpGeneration == request) jumpPending = false
        }
    }
    val favorites by model.favorites.collectAsStateWithLifecycle()
    val ranks = if (selection.scope.isNotBlank()) listRanks(model, selection.scope) else emptyMap()
    val target = LocalLibraryZoom.current ?: LibraryZoomTarget(model, selection.filter.name + ":detail")
    val height = if (!numbered) settings.visual.libraryDensities[target.key] ?: 65 else settings.visual.songRowHeight
    val zoom = remember(list, target) { SongZoom(height) }
    LaunchedEffect(zoom, height) { zoom.height = closestSongHeight(height.toFloat()).toFloat() }
    if (LocalCollectionGrid.current && selection.filter == TrackFilter.FAVORITES && songs.itemCount > 0) {
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        val scope = rememberCoroutineScope()
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(libraryCells(zoom.height), state = grid,
                modifier = Modifier.fillMaxSize().gridZoom(grid, zoom, settings.visual.pinchLibrary) { target.save(it) },
                contentPadding = PaddingValues(start = 8.dp, end = if (letters.isEmpty()) 8.dp else 40.dp, bottom = bottom + 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(songs.itemCount, key = songs.itemKey { it.id }) { i ->
                    songs[i]?.let { track ->
                        TrackRow(model, track, track.id in favorites, track.id == playingId, playlistId, allowPlaylistActions,
                            selection.scope, ranks[track.id]?.pinned == true, false, false, null, null,
                            songMetrics(zoom.height), located = false, tile = true) { model.play(track, selection) }
                    } ?: Box(Modifier.height(138.dp))
                }
            }
            CollectionRail(letters, bottom, { grid.firstVisibleItemIndex }) { target ->
                scope.launch { grid.scrollToItem(target) }
            }
        }
        return
    }
    val metrics = songMetrics(zoom.height)
    val rankStyle = if (numbered) songRankStyle(songs.itemCount, metrics.font) else null
    Box(Modifier.fillMaxSize().scrollIndicator(list)) {
        // Measuring only headers or the loading row would clamp a restored deep
        // index before Paging has provided the real item count.
        if (list.waitForSongPage(songs.loadState.refresh, songs.itemCount, jumpPending)) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        } else {
            androidx.compose.foundation.lazy.LazyColumn(state = list, contentPadding = centering.padding(bottom + 8.dp),
                modifier = Modifier.fillMaxSize().testTag("song-list").padding(end = if (letters.isEmpty()) 0.dp else 32.dp)
                    .songZoom(list, zoom, if (numbered) settings.visual.pinchSongRows else settings.visual.pinchLibrary) { value ->
                        if (!numbered) target.save(value) else model.editVisual { it.copy(songRowHeight = value) }
                    }) {
                header(total)
                if (songs.itemCount == 0 && songs.loadState.refresh is LoadState.NotLoading) item {
                    EmptyScene(Glyph.Music, stringResource(empty), detail?.let { stringResource(it) })
                }
                items(songs.itemCount, key = songs.itemKey { "track:" + it.id }) { index ->
                    val track = songs[index]
                    if (track == null) {
                        Box(Modifier.fillMaxWidth().height((metrics.height + 1f).dp))
                        return@items
                    }
                    TrackRow(model, track, track.id in favorites, track.id == playingId, playlistId, allowPlaylistActions,
                        selection.scope, ranks[track.id]?.pinned == true, track.id in selected, selectTrack != null,
                        if (!numbered) null else index + 1, rankStyle, metrics,
                        centering.highlight == "track:" + track.id) {
                        if (selectTrack != null) selectTrack(track.id) else model.play(track, selection)
                    }
                }
                val load = if (songs.loadState.refresh is LoadState.NotLoading) songs.loadState.append else songs.loadState.refresh
                pageLoadState(load, songs::retry)
            }
        }
        CollectionRail(letters, bottom, { list.firstVisibleItemIndex - headerCount }) { target -> jump(target, null) }
    }
}

@Composable
private fun TrackRow(
    model: MainViewModel, track: Track, favored: Boolean, playing: Boolean, playlistId: Long?,
    allowPlaylistActions: Boolean, scope: String, pinned: Boolean, checked: Boolean, selecting: Boolean,
    number: Int?, rankStyle: SongRankStyle?, metrics: SongMetrics, located: Boolean, tile: Boolean = false, onPlay: () -> Unit,
) {
    var menu by remember(track.id) { mutableStateOf(false) }
    val edit = LocalEditTrack.current
    var fileActions by rememberSaveable(track.id) { mutableStateOf(false) }
    var playlistPicker by rememberSaveable { mutableStateOf(false) }
    var createPlaylist by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colors
    val chooseCover = coverPicker(model, track.id)
    val more: @Composable () -> Unit = {
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true },
                modifier = Modifier.testTag("track-menu:" + track.id))
            GlassMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; edit(track.id) }) { Text(stringResource(R.string.metadata_title)) }
                if (scope.isNotBlank()) PinMenuItem(pinned) { menu = false; model.togglePin(scope, track.id) }
                DropdownMenuItem({ menu = false; chooseCover() }) { Text(stringResource(R.string.cover_change)) }
                DropdownMenuItem({ menu = false; model.changeCover(track.id, null) }) { Text(stringResource(R.string.cover_reset)) }
                DropdownMenuItem({ menu = false; model.toggleFavorite(track.id) }) {
                    Text(stringResource(if (favored) R.string.favorite_remove else R.string.favorite_add))
                }
                DropdownMenuItem({ menu = false; model.addToQueue(track, true) }) { Text(stringResource(R.string.play_next)) }
                DropdownMenuItem({ menu = false; model.addToQueue(track, false) }) { Text(stringResource(R.string.add_to_queue)) }
                if (!track.id.startsWith("plugin:")) DropdownMenuItem({ menu = false; fileActions = true }) {
                    Text(stringResource(R.string.track_actions))
                }
                if (allowPlaylistActions) DropdownMenuItem({ menu = false; playlistPicker = true }) {
                    Text(stringResource(R.string.add_to_playlist))
                }
                if (playlistId != null) DropdownMenuItem({ menu = false; model.removeFromPlaylist(playlistId, track) }) {
                    Text(stringResource(R.string.remove_from_playlist))
                }
            }
        }
    }
    if (tile) {
        Column(Modifier.fillMaxWidth().glassCard()
            .rowActions(active = menu, open = onPlay) { menu = true }.testTag("track:" + track.id).padding(4.dp)) {
            Box {
                LibraryCover(model, track, Modifier.fillMaxWidth().aspectRatio(1f).clip(artworkShape()))
                if (pinned) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 16.dp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SongLabels(songTitle(track.id, track.title), track.artist, metrics.font, Modifier.weight(1f))
                more()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = metrics.height.dp)
                .background(if (located) LocalDecorativeAccent.current.copy(alpha = .36f)
                    else if (playing || checked) LocalDecorativeAccent.current.copy(alpha = .18f) else color.background.copy(alpha = 0f))
                .rowActions(!selecting, menu, onPlay) { menu = true }
                .testTag("track:" + track.id).padding(start = if (number != null) 4.dp else 16.dp, end = 4.dp,
                    top = metrics.inset, bottom = metrics.inset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (number != null && rankStyle != null) SongRank(number, rankStyle, "song-number:" + track.id)
            Artwork(track, model.covers, if (number == null) (metrics.cover + 8f).dp else metrics.cover.dp)
            val description = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString("  ·  ")
            SongLabels(songTitle(track.id, track.title).ifBlank { stringResource(R.string.unknown_title) },
                description.ifBlank { stringResource(R.string.unknown_artist) }, metrics.font,
                Modifier.weight(1f).padding(start = 10.dp, end = 4.dp))
            if (pinned) GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 15.dp)
            if (favored) GlyphIcon(Glyph.HeartOn, tint = favoriteInk(), size = 16.dp)
            if (selecting) Checkbox(checked, { onPlay() }, Modifier.testTag("select-track:" + track.id))
            else more()
        }
        Divider(Modifier.padding(start = if (rankStyle == null) (40f + metrics.cover).dp else rankStyle.width + (20f + metrics.cover).dp),
            color = color.onSurface.copy(alpha = .08f))
    }

    if (fileActions) SongFileDialog(model, track) { fileActions = false }
    if (playlistPicker) {
        val options by model.playlists.collectAsStateWithLifecycle()
        PlaylistPicker(options.filterNot { it.id == playlistId }, { playlistPicker = false }, { playlistPicker = false; createPlaylist = true }) { id ->
            model.addToPlaylist(id, track); playlistPicker = false
        }
    }
    if (createPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { createPlaylist = false },
        onSubmit = { model.createPlaylist(it, track.id); createPlaylist = false })
}

@Composable
internal fun PlaylistPicker(items: List<PlaylistSummary>, onClose: () -> Unit, onNew: () -> Unit, onSelect: (Long) -> Unit) {
    GlassAlert(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.add_to_playlist)) },
        text = {
            TrackedColumn(Modifier.heightIn(max = 280.dp)) {
                items(items, key = { it.id }) { playlist ->
                    Text(playlist.name, Modifier.fillMaxWidth().clickable { onSelect(playlist.id) }.padding(vertical = 14.dp))
                }
                if (items.isEmpty()) item { Text(stringResource(R.string.empty_playlists)) }
            }
        },
        confirmButton = { SmallAction(onClick = onNew) { Text(stringResource(R.string.new_playlist)) } },
        dismissButton = { SmallAction(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun LazyListScope.pageLoadState(state: LoadState, retry: () -> Unit) {
    when (state) {
        LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp)) }
        is LoadState.Error -> item {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.action_failed))
                SmallAction(onClick = retry) { Text(stringResource(R.string.retry)) }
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
