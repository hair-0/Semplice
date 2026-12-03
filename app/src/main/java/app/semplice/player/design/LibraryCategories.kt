package app.semplice.player.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.library.LibraryCategory
import kotlinx.coroutines.isActive
import kotlin.math.abs

@Composable
internal fun LibraryCategories(
    savedOrder: List<LibraryCategory>, current: LibraryCategory, select: (LibraryCategory) -> Unit,
    saveOrder: (List<LibraryCategory>) -> Unit,
) {
    val list = rememberLazyListState()
    val persisted by rememberUpdatedState(savedOrder)
    val commit by rememberUpdatedState(saveOrder)
    var draft by remember { mutableStateOf<List<LibraryCategory>?>(null) }
    var dragged by remember { mutableStateOf<LibraryCategory?>(null) }
    var finger by remember { mutableFloatStateOf(0f) }
    val edge = with(LocalDensity.current) { 42.dp.toPx() }
    val order = draft ?: savedOrder

    LaunchedEffect(savedOrder) { if (dragged == null) draft = null }

    fun move(item: LibraryCategory, to: Int, from: List<LibraryCategory>): List<LibraryCategory> =
        from.toMutableList().apply { remove(item); add(to, item) }

    fun moveUnderFinger() {
        val item = dragged ?: return
        val now = draft ?: persisted
        val layout = list.layoutInfo
        val position = finger + layout.viewportStartOffset
        val closest = layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - position) } ?: return
        val target = LibraryCategory.entries.firstOrNull { it.name == closest.key } ?: return
        if (target != item) draft = move(item, now.indexOf(target), now)
    }

    LaunchedEffect(dragged, edge) {
        if (dragged == null) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            val width = list.layoutInfo.viewportSize.width
            val amount = when {
                finger < edge -> -((edge - finger) / edge).coerceIn(0f, 1f) * 15
                finger > width - edge -> ((finger - width + edge) / edge).coerceIn(0f, 1f) * 15
                else -> 0f
            }
            if (amount != 0f && list.scrollBy(amount) != 0f) moveUnderFinger()
        }
    }

    LazyRow(
        state = list,
        modifier = Modifier.fillMaxWidth().selectableGroup().testTag("library-category-strip")
            .pointerInput(list) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val layout = list.layoutInfo
                    val x = down.position.x + layout.viewportStartOffset
                    val hit = layout.visibleItemsInfo.firstOrNull { x >= it.offset && x < it.offset + it.size }
                    val candidate = LibraryCategory.entries.firstOrNull { it.name == hit?.key } ?: return@awaitEachGesture
                    var result: List<LibraryCategory>? = null
                    try {
                        // Offer normal taps and horizontal swipes to the LazyRow. Claim an
                        // intentional horizontal drag only after the long-press duration.
                        awaitPointerEvent(PointerEventPass.Final)
                        while (true) {
                            val touch = awaitPointerEvent(PointerEventPass.Initial).changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (touch.isConsumed) break
                            if (!touch.pressed) {
                                if (dragged != null) { touch.consume(); result = draft }
                                break
                            }
                            val movement = touch.position - down.position
                            if (dragged == null && movement.getDistance() > viewConfiguration.touchSlop) {
                                if (touch.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis ||
                                    abs(movement.x) <= abs(movement.y)
                                ) break
                                dragged = candidate
                                draft = persisted
                            }
                            if (dragged != null) {
                                touch.consume()
                                finger = touch.position.x
                                moveUnderFinger()
                            }
                        }
                    } finally {
                        dragged = null
                        draft = null
                    }
                    result?.takeIf { it != persisted }?.let(commit)
                }
            },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(order, key = { it.name }) { category ->
            val index = order.indexOf(category)
            val earlier = stringResource(R.string.move_earlier)
            val later = stringResource(R.string.move_later)
            ChoicePill(stringResource(category.label), category == current, { select(category) },
                Modifier.testTag("library-" + category.name).semantics {
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(earlier) { saveOrder(move(category, index - 1, order)); true })
                        if (index < order.lastIndex) add(CustomAccessibilityAction(later) { saveOrder(move(category, index + 1, order)); true })
                    }
                })
        }
    }
}
