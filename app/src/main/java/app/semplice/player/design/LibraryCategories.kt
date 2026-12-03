package app.semplice.player.design

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.Switch
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.library.LibraryCategory
import kotlin.math.abs

@Composable
internal fun LibraryCategories(savedOrder: List<LibraryCategory>, current: LibraryCategory, select: (LibraryCategory) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().selectableGroup().testTag("library-category-strip"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(savedOrder, key = { it.name }) { category ->
            ChoicePill(stringResource(category.label), category == current, { select(category) },
                Modifier.testTag("library-" + category.name))
        }
    }
}

internal fun moveCategory(order: List<LibraryCategory>, item: LibraryCategory, delta: Int): List<LibraryCategory> {
    val from = order.indexOf(item)
    val to = from + delta
    if (from < 0 || to !in order.indices) return order
    return order.toMutableList().apply { removeAt(from); add(to, item) }
}

@Composable
internal fun EditLibraryCategories(initial: List<LibraryCategory>, initialHidden: Set<LibraryCategory>,
    onClose: () -> Unit, onSave: (List<LibraryCategory>, Set<LibraryCategory>) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var hidden by remember(initialHidden) { mutableStateOf(initialHidden) }
    fun move(item: LibraryCategory, by: Int) { draft = moveCategory(draft, item, by) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.edit_library_tabs)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 354.dp).testTag("edit-library-order")) {
                items(draft, key = { it.name }) { item ->
                    val index = draft.indexOf(item)
                    val moveRow by rememberUpdatedState<(Int) -> Unit>({ move(item, it) })
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(40.dp, 48.dp).testTag("category-drag-" + item.name).pointerInput(item) {
                                var distance = 0f
                                detectDragGestures(onDragStart = { distance = 0f }) { change, drag ->
                                    change.consume()
                                    distance += drag.y
                                    val step = 40.dp.toPx()
                                    while (abs(distance) >= step) {
                                        val direction = if (distance > 0) 1 else -1
                                        moveRow(direction)
                                        distance -= step * direction
                                    }
                                }
                            }, contentAlignment = Alignment.Center,
                        ) { GlyphIcon(Glyph.Reorder) }
                        Text(stringResource(item.label), Modifier.weight(1f).padding(end = 2.dp))
                        val showing = item !in hidden
                        Switch(showing, { show -> hidden = if (show) hidden - item else hidden + item },
                            enabled = !showing || draft.count { it !in hidden } > 1,
                            modifier = Modifier.testTag("category-show-" + item.name))
                        GlyphButton(Glyph.Up, stringResource(R.string.move_earlier), { move(item, -1) },
                            Modifier.testTag("category-up-" + item.name), enabled = index > 0)
                        GlyphButton(Glyph.ArrowDown, stringResource(R.string.move_later), { move(item, 1) },
                            Modifier.testTag("category-down-" + item.name), enabled = index < draft.lastIndex)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft, hidden) }, modifier = Modifier.testTag("save-library-order")) {
            Text(stringResource(R.string.save))
        } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
