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
import app.semplice.player.design.ScriptText as Text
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
    val selected = savedOrder.indexOf(current).coerceAtLeast(0)
    val strip = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = selected)
    androidx.compose.runtime.LaunchedEffect(current, savedOrder) {
        val visible = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == selected }
        if (visible == null || visible.offset < strip.layoutInfo.viewportStartOffset ||
            visible.offset + visible.size > strip.layoutInfo.viewportEndOffset) strip.scrollToItem(selected)
    }
    LazyRow(
        state = strip, modifier = Modifier.fillMaxWidth().selectableGroup().testTag("library-category-strip"),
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
    initialDefault: LibraryCategory, bottom: androidx.compose.ui.unit.Dp, onClose: () -> Unit,
    onSave: (List<LibraryCategory>, Set<LibraryCategory>, LibraryCategory) -> Unit) {
    var draft by androidx.compose.runtime.saveable.rememberSaveable(initial) { mutableStateOf(initial) }
    var hidden by androidx.compose.runtime.saveable.rememberSaveable(initialHidden) { mutableStateOf(initialHidden) }
    fun move(item: LibraryCategory, by: Int) { draft = moveCategory(draft, item, by) }
    var preferred by androidx.compose.runtime.saveable.rememberSaveable(initialDefault) {
        mutableStateOf(initialDefault.takeIf { it !in initialHidden } ?: initial.first { it !in initialHidden })
    }
    androidx.activity.compose.BackHandler(onBack = onClose)
    PageColumn(true, Modifier.fillMaxWidth()) {
        TopLine(stringResource(R.string.edit_library_tabs), onClose) {
            TextButton(onClick = { onSave(draft, hidden, preferred) }, modifier = Modifier.testTag("save-library-order")) {
                Text(stringResource(R.string.save))
            }
        }
        LazyColumn(Modifier.fillMaxWidth().testTag("edit-library-order"),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottom + 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(stringResource(R.string.library_default_hint), Modifier.padding(8.dp)) }
                items(draft, key = { it.name }) { item ->
                    val index = draft.indexOf(item)
                    val moveRow by rememberUpdatedState<(Int) -> Unit>({ move(item, it) })
                    Row(Modifier.fillMaxWidth().glassCard().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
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
                        val label = stringResource(item.label)
                        GlyphButton(if (item == preferred) Glyph.StarOn else Glyph.Star,
                            stringResource(R.string.library_default_for, label), { preferred = item },
                            Modifier.testTag("category-default-" + item.name), enabled = item !in hidden,
                            tint = if (item == preferred) LocalDecorativeAccent.current else supportingColor())
                        Text(label, Modifier.weight(1f).padding(end = 2.dp))
                        val showing = item !in hidden
                        Switch(showing, { show ->
                            hidden = if (show) hidden - item else hidden + item
                            if (preferred in hidden) preferred = draft.first { it !in hidden }
                        },
                            enabled = !showing || draft.count { it !in hidden } > 1,
                            modifier = Modifier.testTag("category-show-" + item.name))
                        GlyphButton(Glyph.Up, stringResource(R.string.move_earlier), { move(item, -1) },
                            Modifier.testTag("category-up-" + item.name), enabled = index > 0)
                        GlyphButton(Glyph.ArrowDown, stringResource(R.string.move_later), { move(item, 1) },
                            Modifier.testTag("category-down-" + item.name), enabled = index < draft.lastIndex)
                    }
                }
            item { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } }
        }
    }
}
