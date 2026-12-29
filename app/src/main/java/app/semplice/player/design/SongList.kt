package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import kotlinx.coroutines.launch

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
