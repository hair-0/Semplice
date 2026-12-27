package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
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
import app.semplice.player.data.ListRank
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.LibraryCategory
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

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
internal fun trackListOrder(model: MainViewModel, scope: String, fallback: TrackOrder = TrackOrder.TITLE): TrackOrder? =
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
