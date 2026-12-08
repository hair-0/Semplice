package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val LocalCollectionGrid = compositionLocalOf { false }

@Composable
internal fun <T> LibraryItems(entries: List<T>, bottom: Dp, key: (T) -> Any, modifier: Modifier = Modifier,
    empty: @Composable () -> Unit, header: (@Composable () -> Unit)? = null, row: @Composable (T) -> Unit) {
    if (!LocalCollectionGrid.current || entries.isEmpty()) {
        TrackedColumn(modifier, contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
            if (header != null) item { header() }
            if (entries.isEmpty()) item { empty() }
            items(entries, key = key) { row(it) }
        }
    } else {
        LazyVerticalGrid(GridCells.Adaptive(164.dp), modifier,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottom + 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
            items(entries, key = key) { entry -> Box(Modifier.fillMaxWidth().glassCard().padding(vertical = 6.dp)) { row(entry) } }
        }
    }
}
