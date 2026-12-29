package app.semplice.player.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.PlaylistSummary
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    // Keep large selections out of Android's saved-instance-state transaction.
    var selecting by remember { mutableStateOf(false) }
    var selectMatching by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var copying by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(false) }
    val closeSelection = { selecting = false; selectMatching = false; picked = emptySet<String>() }
    val startSelection = { selecting = true; selectMatching = true }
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
    LaunchedEffect(selection, selecting, selectMatching) {
        if (selecting && selectMatching) {
            try {
                picked = model.library.selectionIds(selection).toSet()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { selectMatching = false }
        }
    }
    val chooseCover = coverPicker(model, playlistCoverId(id))
    val toolbar = when {
        selecting -> stringResource(R.string.selected_count, picked.size)
        collapsed || searching -> title
        else -> stringResource(R.string.playlist_details)
    }
    TopLine(toolbar, if (selecting) closeSelection else if (searching) closeSearch else onBack) {
        if (selecting) {
            GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.add_to_playlist), { copying = true },
                Modifier.testTag("playlist-batch-add"), enabled = picked.isNotEmpty() && !working && !selectMatching)
            GlyphButton(Glyph.PlaylistRemove, stringResource(R.string.remove_from_playlist), { removing = true },
                Modifier.testTag("playlist-batch-remove"), enabled = picked.isNotEmpty() && !working && !selectMatching)
            return@TopLine
        }
        GlyphButton(Glyph.Search, stringResource(R.string.nav_search), { if (searching) closeSearch() else searching = true },
            Modifier.testTag("playlist-search"))
        GlyphButton(Glyph.PlaylistAdd, stringResource(R.string.playlist_add_songs), { pickingSongs = true },
            modifier = Modifier.testTag("playlist-add-songs"))
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) {
                DropdownMenuItem({ menu = false; startSelection() }) { Text(stringResource(R.string.select_songs)) }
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
    if (searching && !selecting) {
        val focus = remember { FocusRequester() }
        OutlinedTextField(query, { query = it.take(250) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus).testTag("playlist-search-input"),
            singleLine = true, enabled = !selecting, label = { Text(stringResource(R.string.search_playlist)) },
            trailingIcon = { GlyphButton(Glyph.Close, stringResource(R.string.clear_search), closeSearch, enabled = !selecting) })
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    if (selecting) {
        val total by remember(selection) { model.library.selectionCount(selection) }.collectAsStateWithLifecycle(0)
        SelectAll(picked.size, total, Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("playlist-select-all"),
            enabled = !working && !selectMatching) {
            if (it) selectMatching = true else picked = emptySet()
        }
    }
    holder.SaveableStateProvider(if (searching) "filtered" else "all") {
        SongList(model, selection, now, bottom, if (searching) R.string.playlist_no_matching_songs else R.string.empty_playlist,
            playlistId = id, allowPlaylistActions = true, headerCount = if (searching) 1 else 2, selected = picked,
            onScrolled = { collapsed = it },
            selectTrack = if (!selecting) null else ({ song ->
                if (!working && !selectMatching) picked = if (song in picked) picked - song else picked + song
            })) {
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
                    GlyphButton(Glyph.MultiSelect, stringResource(R.string.select_songs), startSelection,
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
