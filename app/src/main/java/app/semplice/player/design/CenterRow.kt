package app.semplice.player.design

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun centerDelta(top: Int, rowHeight: Int, viewport: Int, covered: Int): Float =
    top + rowHeight / 2f - (viewport - covered).coerceAtLeast(0) / 2f

@Stable
internal class CenterRow(private val list: LazyListState, private val coveredPx: State<Int>) {
    private data class Target(val index: Int, val key: String, val token: Int)
    private var before by mutableIntStateOf(0)
    private var after by mutableIntStateOf(0)
    private var request by mutableIntStateOf(0)
    private var centered by mutableStateOf<Target?>(null)
    val highlight: String? get() = centered?.key

    @Composable
    fun padding(baseBottom: Dp): PaddingValues = with(LocalDensity.current) {
        PaddingValues(top = before.toDp(), bottom = baseBottom + after.toDp())
    }

    fun release() {
        request++
        centered = null
        if (before > 0) {
            // Removing temporary start padding must not make a scrolled list jump.
            val info = list.layoutInfo
            val anchor = info.visibleItemsInfo.firstOrNull { it.offset + it.size > info.viewportStartOffset }
            if (anchor != null) list.requestScrollToItem(anchor.index, info.viewportStartOffset - anchor.offset)
        }
        before = 0
        after = 0
    }

    suspend fun center(index: Int, key: String) {
        if (index < 0) return
        val token = ++request
        centered = null
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index && it.key == key }) list.scrollToItem(index)
        // Wait for Paging to replace a placeholder. Never centre another song that
        // happened to move into the requested index during a queue/library update.
        withTimeoutOrNull(3500) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.index == index && it.key == key } || token != request }.first { it }
        } ?: return
        val target = Target(index, key, token)
        if (align(target)) centered = target
    }

    private suspend fun align(target: Target): Boolean {
        repeat(5) {
            if (target.token != request) return false
            val info = list.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.index == target.index && it.key == target.key } ?: return false
            val delta = centerDelta(row.offset - info.viewportStartOffset, row.size, info.viewportSize.height, coveredPx.value)
            if (abs(delta) <= 1f) return true
            val residual = delta - list.scrollBy(delta)
            // Only allocate extra space if we actually hit a list boundary.
            if (residual < -1f) before -= residual.roundToInt()
            if (residual > 1f) after += residual.roundToInt()
            if (abs(residual) > 1f) {
                withFrameNanos { }
                withFrameNanos { }
            }
        }
        return false
    }

    @Composable
    fun MaintainHighlight() {
        val target = centered ?: return
        // The keyboard and player bar can finish measuring after the requested row
        // has appeared. Follow those changes only during the short highlight.
        LaunchedEffect(this, target) {
            delay(900)
            if (target == centered) centered = null
        }
        LaunchedEffect(this, target) {
            snapshotFlow { coveredPx.value to list.layoutInfo.viewportSize.height }.collect {
                if (target == centered) align(target)
            }
        }
    }
}

@Composable
internal fun rememberCenterRow(list: LazyListState, covered: Dp = 0.dp): CenterRow {
    val coveredPx = rememberUpdatedState(with(LocalDensity.current) { covered.roundToPx() })
    val state = remember(list) { CenterRow(list, coveredPx) }
    state.MaintainHighlight()
    LaunchedEffect(state) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Stop || it is DragInteraction.Cancel) state.release() }
    }
    return state
}
