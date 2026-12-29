package app.semplice.player.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch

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
    var selectMatching by rememberSaveable { mutableStateOf(false) }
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
    val closeSelection = {
        batchPlaylist = false
        newPlaylist = false
        aiTools = false
        selecting = false
        selectMatching = false
        selected = emptyList<String>()
    }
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
            GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.add_to_playlist), { batchPlaylist = true },
                Modifier.testTag("batch-add-to-playlist"), enabled = !selectMatching && selected.isNotEmpty())
            if (aiEnabled) GlyphButton(Glyph.AudioAI, stringResource(R.string.ai_tools), {
                if (entryIds.size > PLUGIN_SELECTION_LIMIT) model.showMessage(R.string.plugin_selection_limit)
                else aiTools = true
            },
                Modifier.testTag("batch-ai-tools"), enabled = !selectMatching && selected.isNotEmpty())
        } else {
            GlyphButton(Glyph.MultiSelect, stringResource(R.string.select_songs), { selecting = true; selectMatching = true },
                Modifier.testTag("songs-multiselect"), enabled = count > 0)
        }
    }
    if (selecting) {
        SelectAll(entryIds.size, count, Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("songs-select-all"),
            enabled = !selectMatching) {
            if (it) selectMatching = true else selected = emptyList()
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
            selectTrack = if (selecting) ({ id -> if (!selectMatching) selected = if (id in entryIds) selected - id else selected + id }) else null) { total ->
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
    if (aiTools && aiEnabled && selecting && entryIds.isNotEmpty()) {
        extensionPanels.AiBatchDialog(model, entryIds) { aiTools = false }
    } else if (aiTools && !selectMatching && entryIds.isEmpty()) {
        LaunchedEffect(Unit) { aiTools = false }
    }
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
