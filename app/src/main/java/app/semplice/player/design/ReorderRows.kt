package app.semplice.player.design

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.semplice.player.R

/** Only the handle claims a drag. Row controls remain independently clickable. */
@Composable
internal fun <T : Enum<T>> ReorderRows(
    order: List<T>, onOrder: (List<T>) -> Unit, modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(0.dp), label: @Composable (T) -> String,
    content: @Composable RowScope.(T) -> Unit,
) {
    val state = rememberLazyListState()
    val latest by rememberUpdatedState(order)
    val change by rememberUpdatedState(onOrder)
    var dragged by remember { mutableStateOf<T?>(null) }
    var center by remember { mutableFloatStateOf(0f) }
    fun move(from: T, to: Int) {
        val old = latest.indexOf(from)
        if (old >= 0 && to in latest.indices && old != to) {
            change(latest.toMutableList().apply { removeAt(old); add(to, from) })
        }
    }
    fun hitTest(item: T) {
        val visible = state.layoutInfo.visibleItemsInfo
        val current = visible.find { it.key == item.name } ?: return
        if (latest.getOrNull(current.index) != item) return
        val target = if (center >= current.offset + current.size / 2f)
            visible.lastOrNull { it.index > current.index && center > it.offset + it.size / 2f }
        else visible.firstOrNull { it.index < current.index && center < it.offset + it.size / 2f }
        if (target != null) move(item, target.index)
    }
    val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 44.dp.toPx() }
    LaunchedEffect(dragged, state, edge) {
        val item = dragged ?: return@LaunchedEffect
        while (true) {
            withFrameMillis { }
            val layout = state.layoutInfo
            val speed = when {
                center < layout.viewportStartOffset + edge -> (center - layout.viewportStartOffset - edge) / 4
                center > layout.viewportEndOffset - edge -> (center - layout.viewportEndOffset + edge) / 4
                else -> 0f
            }
            if (speed != 0f) { state.scrollBy(speed.coerceIn(-edge, edge)); hitTest(item) }
        }
    }
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    TrackedColumn(modifier, state, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(order, key = { it.name }) { item ->
            val title = label(item)
            val index = order.indexOf(item)
            Row(Modifier.then(if (LocalStyleSettings.current.visual.pageMotion && dragged != item) Modifier.animateItem() else Modifier).fillMaxWidth().zIndex(if (dragged == item) 1f else 0f).graphicsLayer {
                if (dragged == item) {
                    val info = state.layoutInfo.visibleItemsInfo.find { it.key == item.name }
                    translationY = if (info == null) 0f else center - info.offset - info.size / 2f
                }
            }.glassMaterial(androidx.compose.foundation.shape.RoundedCornerShape(LocalCornerRadius.current),
                app.semplice.player.data.SurfaceMaterial.LIQUID, .64f, LocalWallpaperLayers.current)
                .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                content(item)
                Box(Modifier.size(48.dp).testTag("reorder-" + item.name).semantics {
                    contentDescription = title
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(up) { move(item, index - 1); true })
                        if (index < order.lastIndex) add(CustomAccessibilityAction(down) { move(item, index + 1); true })
                    }
                }.focusable().pointerInput(item, state) {
                    detectDragGestures(onDragStart = {
                        state.layoutInfo.visibleItemsInfo.find { it.key == item.name }?.let {
                            center = it.offset + it.size / 2f
                            dragged = item
                        }
                    }, onDragEnd = { dragged = null }, onDragCancel = { dragged = null }) { pointer, delta ->
                        if (dragged == item) { pointer.consume(); center += delta.y; hitTest(item) }
                    }
                }, contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Reorder, size = 20.dp) }
            }
        }
    }
}
