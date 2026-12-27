package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.data.ListRank
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.OrderedItems
import app.semplice.player.library.orderItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.semplice.player.MainViewModel
import kotlin.math.roundToInt

internal data class LibraryZoomTarget(val model: MainViewModel, val key: String) {
    fun save(height: Int) = model.editVisual { style ->
        style.copy(libraryDensities = style.libraryDensities + (key to height))
    }
}
internal val LocalLibraryZoom = staticCompositionLocalOf<LibraryZoomTarget?> { null }
internal val LocalCollectionMetrics = compositionLocalOf { songMetrics(65f) }

internal fun libraryColumns(availableDp: Float, height: Float): Int {
    val density = closestSongHeight(height)
    val cell = when (density) { 48 -> 100f; 56 -> 127f; 76 -> 203f; 88 -> 284f; else -> 160f }
    val minimum = if (density > 65 || availableDp < 215f) 1 else 2
    return (availableDp / cell).roundToInt().coerceIn(minimum, (availableDp / 98f).toInt().coerceAtLeast(minimum))
}

@Composable internal fun libraryCells(height: Float): GridCells = remember(closestSongHeight(height)) {
    object : GridCells {
        override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
            val count = libraryColumns((availableSize + spacing) / density, height)
            val width = (availableSize - spacing * (count - 1)).coerceAtLeast(0)
            return List(count) { width / count + if (it < width % count) 1 else 0 }
        }
    }
}

@Composable private fun ScaledCollection(metrics: SongMetrics, content: @Composable () -> Unit) {
    val parent = LocalDensity.current
    CompositionLocalProvider(LocalCollectionMetrics provides metrics,
        LocalDensity provides Density(parent.density, parent.fontScale * metrics.font), content = content)
}

internal val LocalCollectionGrid = compositionLocalOf { false }

@Composable
internal fun <T> rememberCollectionOrder(
    items: List<T>, ranks: Map<String, ListRank>, order: TrackOrder,
    id: (T) -> String, name: (T) -> String,
): OrderedItems<T> {
    // Never keep rows from a previous list. For example a finished download may now be active.
    var result by remember(items) { mutableStateOf(OrderedItems(items)) }
    LaunchedEffect(items, ranks, order) {
        result = withContext(Dispatchers.Default) {
            orderItems(items, ranks, order, id, name) { ensureActive() }
        }
    }
    return result
}

@Composable
internal fun BoxScope.CollectionRail(positions: Map<String, Int>, bottom: Dp, first: () -> Int, jump: (Int) -> Unit) {
    if (positions.isEmpty()) return
    val visual = LocalStyleSettings.current.visual
    val end = if (visual.showScrollThumb) visual.scrollThumb.coerceIn(1, 10).dp else 0.dp
    val sections = remember(positions) { positions.entries.sortedBy { it.value } }
    val latest by rememberUpdatedState(first)
    val current by remember(sections) { derivedStateOf {
        val index = latest()
        sections.lastOrNull { it.value <= index }?.key
    } }
    AlphabetRail(positions, jump, Modifier.align(Alignment.CenterEnd).padding(end = end, top = 4.dp,
        bottom = bottom + 8.dp), current)
}

@Composable
internal fun <T> LibraryItems(entries: List<T>, bottom: Dp, key: (T) -> Any, modifier: Modifier = Modifier,
    alphabet: Map<String, Int> = emptyMap(), albumTiles: Boolean = false,
    empty: @Composable () -> Unit, header: (@Composable () -> Unit)? = null, row: @Composable (T) -> Unit) {
    val positions = if (LocalStyleSettings.current.alphabet) alphabet else emptyMap()
    val indexPadding = if (positions.isEmpty()) 0.dp else 32.dp
    val scope = rememberCoroutineScope()
    val head = if (header == null) 0 else 1
    val target = LocalLibraryZoom.current
    val visual = LocalStyleSettings.current.visual
    val height = target?.let { visual.libraryDensities[it.key] } ?: 65
    val zoom = remember(target, head) { SongZoom(height, head) }
    LaunchedEffect(zoom, height) { zoom.height = closestSongHeight(height.toFloat()).toFloat() }
    val enabled = target != null && visual.pinchLibrary && entries.isNotEmpty()
    val metrics = songMetrics(zoom.height)
    Box(Modifier.fillMaxSize()) {
        // Keep the same lazy layout while Room emits its initial empty snapshot.
        // Swapping a prefetched list for a grid during a page transition detaches its
        // measured children. Give the empty view its own slot instead.
        if (!LocalCollectionGrid.current) {
            val state = rememberLazyListState()
            TrackedColumn(modifier.fillMaxSize().songZoom(state, zoom, enabled) { target?.save(it) }, state = state,
                contentPadding = PaddingValues(end = indexPadding, bottom = bottom + 8.dp)) {
                if (header != null) item { header() }
                if (entries.isEmpty()) item { empty() }
                items(entries, key = key) { entry -> ScaledCollection(metrics) { row(entry) } }
            }
            CollectionRail(positions, bottom, { state.firstVisibleItemIndex - head }) {
                scope.launch { state.scrollToItem(it + head) }
            }
        } else {
            val state = rememberLazyGridState()
            val cells = libraryCells(zoom.height)
            LazyVerticalGrid(cells, modifier.fillMaxSize().gridZoom(state, zoom, enabled) { target?.save(it) }, state = state,
                contentPadding = PaddingValues(start = 10.dp, end = indexPadding + 10.dp, bottom = bottom + 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (header != null) item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { header() }
                if (entries.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") { empty() }
                items(entries, key = key) { entry ->
                    ScaledCollection(metrics) {
                        if (albumTiles) row(entry)
                        else Box(Modifier.fillMaxWidth().glassCard().padding(vertical = 6.dp)) { row(entry) }
                    }
                }
            }
            CollectionRail(positions, bottom, { state.firstVisibleItemIndex - head }) {
                scope.launch { state.scrollToItem(it + head) }
            }
        }
    }
}
