package app.semplice.player.design

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.library.LibraryCategory

@Composable
internal fun LibraryCategories(savedOrder: List<LibraryCategory>, current: LibraryCategory, select: (LibraryCategory) -> Unit) {
    val selected = savedOrder.indexOf(current).coerceAtLeast(0)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
        .testTag("library-category-strip")) {
        BubbleTabs(savedOrder.map { stringResource(it.label) }, selected, framed = true,
            itemTag = { "library-" + savedOrder[it].name }) { select(savedOrder[it]) }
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
    var preferred by androidx.compose.runtime.saveable.rememberSaveable(initialDefault) {
        mutableStateOf(initialDefault.takeIf { it !in initialHidden } ?: initial.first { it !in initialHidden })
    }
    androidx.activity.compose.BackHandler(onBack = onClose)
    PageColumn(true, Modifier.fillMaxWidth()) {
        TopLine(stringResource(R.string.edit_library_tabs), onClose) {
            SmallAction(onClick = { onSave(draft, hidden, preferred) }, modifier = Modifier.testTag("save-library-order")) {
                Text(stringResource(R.string.save))
            }
        }
        Text(stringResource(R.string.library_default_hint), Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        ReorderList(draft, { draft = it }, Modifier.weight(1f, fill = false).fillMaxWidth().testTag("edit-library-order"),
            PaddingValues(horizontal = 10.dp), label = { stringResource(it.label) }, itemKey = { it.name },
            handlePrefix = "category-drag-") { item ->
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
        }
        SmallAction(onClick = onClose, modifier = Modifier.padding(start = 12.dp, bottom = bottom + 8.dp)) {
            Text(stringResource(R.string.cancel))
        }
    }
}
