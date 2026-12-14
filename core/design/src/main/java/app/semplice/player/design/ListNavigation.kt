package app.semplice.player.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

internal val LocalLocateSong = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
internal fun Modifier.scrollIndicator(state: LazyListState): Modifier {
    val appearance = LocalStyleSettings.current.visual
    if (!appearance.showScrollThumb) return this
    val accent = LocalDecorativeAccent.current
    return drawWithContent {
        drawContent()
        if (!state.isScrollInProgress) return@drawWithContent
        val layout = state.layoutInfo
        val shown = layout.visibleItemsInfo
        if (shown.isEmpty() || layout.totalItemsCount <= shown.size || size.height <= 0f) return@drawWithContent
        val visible = shown.size.toFloat()
        val thumb = (size.height * visible / layout.totalItemsCount).coerceIn(22.dp.toPx().coerceAtMost(size.height), size.height)
        val first = shown.first()
        val fraction = (first.index - first.offset.toFloat() / first.size.coerceAtLeast(1)) /
            (layout.totalItemsCount - visible).coerceAtLeast(1f)
        val width = appearance.scrollThumb.coerceIn(1, 10).dp.toPx()
        drawRoundRect(accent.copy(alpha = .84f), Offset(size.width - width, (size.height - thumb) * fraction.coerceIn(0f, 1f)),
            Size(width, thumb), CornerRadius(width / 2))
    }
}

@Composable
internal fun TrackedColumn(
    modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp), reverseLayout: Boolean = false,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start, userScrollEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(modifier.scrollIndicator(state), state, contentPadding, reverseLayout,
        verticalArrangement, horizontalAlignment, userScrollEnabled = userScrollEnabled, content = content)
}
