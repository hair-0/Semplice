package app.semplice.player.design

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.ListRank
import app.semplice.player.library.TrackOrder
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

internal data class OrderRow(val id: String, val title: String)
internal fun playlistCoverId(id: Long) = "playlist-cover:$id"

@Composable
internal fun listOrder(model: MainViewModel, scope: String, default: TrackOrder = TrackOrder.TITLE): TrackOrder {
    val mode by remember(model, scope) { model.library.mode(scope) }.collectAsStateWithLifecycle(null)
    return TrackOrder.entries.firstOrNull { it.name == mode?.order } ?: default
}
@Composable
internal fun listRanks(model: MainViewModel, scope: String): Map<String, ListRank> {
    val rows by remember(model, scope) { model.library.ranks(scope) }.collectAsStateWithLifecycle(emptyList())
    return remember(rows) { rows.associateBy { it.itemId } }
}

@Composable
internal fun ListOrderButton(model: MainViewModel, scope: String, order: TrackOrder,
    glyph: Glyph = Glyph.Sort, tag: String = "order-options", recentOption: Boolean = false,
    extra: @Composable ColumnScope.(() -> Unit) -> Unit = {},
    rows: suspend () -> List<OrderRow>) {
    var menu by remember(scope) { mutableStateOf(false) }
    var edit by remember(scope) { mutableStateOf(false) }
    val load by rememberUpdatedState(rows)
    Box {
        GlyphButton(glyph, stringResource(if (glyph == Glyph.More) R.string.more else R.string.sort),
            { menu = true }, Modifier.testTag(tag))
        GlassMenu(menu, { menu = false }) {
            extra { menu = false }
            val options = if (recentOption) listOf(TrackOrder.RECENT, TrackOrder.TITLE, TrackOrder.CUSTOM)
                else listOf(TrackOrder.TITLE, TrackOrder.CUSTOM)
            for (option in options) {
                DropdownMenuItem({ menu = false; model.setListOrder(scope, option) }) {
                    Text(stringResource(option.label), Modifier.weight(1f))
                    if (option == order) GlyphIcon(Glyph.Check, tint = MaterialTheme.colors.primary)
                }
            }
            DropdownMenuItem({ menu = false; edit = true }) { Text(stringResource(R.string.sort_edit_order)) }
        }
    }
    if (edit) {
        val loaded by produceState<List<OrderRow>?>(null, scope) {
            value = try { load() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                model.showMessage(R.string.action_failed)
                edit = false
                emptyList()
            }
        }
        val ranks = listRanks(model, scope)
        val initial = loaded
        if (initial == null) GlassAlert(onDismissRequest = { edit = false },
            text = { androidx.compose.material.LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = { TextButton({ edit = false }) { Text(stringResource(R.string.cancel)) } })
        else EditListOrder(initial, ranks, { edit = false }) {
            model.reorderList(scope, it); edit = false
        }
    }
}

@Composable
private fun EditListOrder(initial: List<OrderRow>, ranks: Map<String, ListRank>, close: () -> Unit,
    apply: (List<String>) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    GlassAlert(onDismissRequest = close, title = { Text(stringResource(R.string.sort_edit_order)) },
        text = {
            if (draft.isEmpty()) Text(stringResource(R.string.empty_library))
            else ReorderList(draft, { draft = it }, Modifier.fillMaxWidth().heightIn(max = 380.dp),
                PaddingValues(0.dp), label = { it.title }, itemKey = { it.id }, handlePrefix = "drag-order:",
                allowed = { a, b -> (ranks[a.id]?.pinned == true) == (ranks[b.id]?.pinned == true) }) { row ->
                if (ranks[row.id]?.pinned == true) GlyphIcon(Glyph.Pin, size = 14.dp)
                Text(row.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        confirmButton = { TextButton({ apply(draft.map { it.id }) }, enabled = draft.isNotEmpty()) {
            Text(stringResource(R.string.save))
        } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun DragOrderHandle(key: String, rowHeight: Dp, canMoveUp: Boolean, canMoveDown: Boolean, onDrop: (Int) -> Unit) {
    val drop by rememberUpdatedState(onDrop)
    var dragging by remember(key) { mutableStateOf(false) }
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    Box(Modifier.size(48.dp).testTag("drag-order:$key").semantics(mergeDescendants = true) {
        customActions = buildList {
            if (canMoveUp) add(CustomAccessibilityAction(up) { drop(-1); true })
            if (canMoveDown) add(CustomAccessibilityAction(down) { drop(1); true })
        }
    }.focusable().pointerInput(key, rowHeight) {
        var delta = 0f
        detectDragGestures(onDragStart = { dragging = true; delta = 0f },
            onDragEnd = { dragging = false; drop((delta / rowHeight.toPx()).roundToInt()) },
            onDragCancel = { dragging = false }) { change, distance -> change.consume(); delta += distance.y }
    }, contentAlignment = Alignment.Center) {
        GlyphIcon(Glyph.Reorder, stringResource(R.string.sort_edit_order),
            tint = if (dragging) MaterialTheme.colors.primary else supportingColor())
    }
}

@Composable
internal fun PinMenuItem(pinned: Boolean, click: () -> Unit) {
    DropdownMenuItem(click) { Text(stringResource(if (pinned) R.string.unpin_item else R.string.pin_item)) }
}

@Composable
internal fun PinOnlyMenu(pinned: Boolean, onPin: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyph.More, stringResource(R.string.more), { show = true })
        GlassMenu(show, { show = false }) { PinMenuItem(pinned) { show = false; onPin() } }
    }
}
