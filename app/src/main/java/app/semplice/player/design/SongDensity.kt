package app.semplice.player.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.PlaylistHeader
import app.semplice.player.data.StylePage
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal val songHeights = listOf(48, 56, 65, 76, 88)
private val covers = listOf(30, 34, 38, 48, 58)
private val fontPercents = listOf(85, 92, 100, 108, 116)
private val sizes = listOf(R.string.song_size_tiny, R.string.song_size_small, R.string.song_size_normal,
    R.string.song_size_large, R.string.song_size_largest)

internal fun closestSongHeight(height: Float) = songHeights.minBy { abs(it - height) }

internal data class SongMetrics(val height: Float, val cover: Float, val font: Float) {
    // Keep the icon and checkbox touch targets at 48 dp even at the smallest size.
    val inset get() = ((height - 48f) / 2f).coerceIn(0f, 5f).dp
}

internal fun songMetrics(raw: Float): SongMetrics {
    val height = raw.coerceIn(48f, 88f)
    val high = songHeights.indexOfFirst { it >= height }.coerceAtLeast(1)
    val low = high - 1
    val fraction = (height - songHeights[low]) / (songHeights[high] - songHeights[low])
    fun scaled(values: List<Int>) = values[low] + (values[high] - values[low]) * fraction
    return SongMetrics(height, scaled(covers), scaled(fontPercents) / 100f)
}

internal data class SongRankStyle(val width: Dp, val text: androidx.compose.ui.text.TextStyle)

@Composable
internal fun songRankStyle(count: Int, scale: Float): SongRankStyle {
    val measurer = rememberTextMeasurer(cacheSize = 10)
    val settings = LocalStyleSettings.current.visual.typeOverrides
    val tuning = settings["SONGS/BODY"] ?: settings["SONGS/ALL"] ?: settings["GLOBAL/BODY"] ?: settings["GLOBAL/ALL"]
    val base = MaterialTheme.typography.body2
    val style = base.copy(fontFamily = LocalNumberFont.current, fontSize = base.fontSize * scale * ((tuning?.englishSize ?: 100) / 100f))
    val density = LocalDensity.current
    val digits = maxOf(1, count).toString().length
    return remember(measurer, style, digits, density) {
        val widest = ('0'..'9').maxOf { measurer.measure(it.toString(), style).size.width }
        SongRankStyle(with(density) { (widest * digits).toDp() + 2.dp }, style)
    }
}

@Composable
internal fun SongRank(number: Int, format: SongRankStyle, tag: String) {
    androidx.compose.material.Text(number.toString(), Modifier.padding(end = 6.dp).width(format.width).testTag(tag),
        style = format.text, color = supportingColor(), maxLines = 1, textAlign = TextAlign.End)
}

@Composable
internal fun SongLabels(title: String, subtitle: String, scale: Float, modifier: Modifier) {
    val titleStyle = MaterialTheme.typography.subtitle1
    val caption = MaterialTheme.typography.caption
    Column(modifier) {
        ScriptText(title, style = titleStyle, fontSize = titleStyle.fontSize * scale,
            lineHeight = if (titleStyle.lineHeight.isSpecified) titleStyle.lineHeight * scale else titleStyle.lineHeight,
            color = MaterialTheme.colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ScriptText(subtitle, style = caption, fontSize = caption.fontSize * scale,
            lineHeight = if (caption.lineHeight.isSpecified) caption.lineHeight * scale else caption.lineHeight,
            color = supportingColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private data class PinchAnchor(val key: Any, val fraction: Float, val screenY: Float)

@Stable
internal class SongZoom(initialHeight: Int, private val headerCount: Int? = null) {
    var height by mutableFloatStateOf(closestSongHeight(initialHeight.toFloat()).toFloat())
    private var anchor: PinchAnchor? = null

    fun anchorAt(list: LazyListState, y: Float): Boolean {
        anchor = null
        val info = list.layoutInfo
        val inside = y + info.viewportStartOffset
        val row = info.visibleItemsInfo.firstOrNull { inside >= it.offset && inside < it.offset + it.size } ?: return false
        if (if (headerCount != null) row.index < headerCount else (row.key as? String)?.startsWith("track:") != true) return false
        anchor = PinchAnchor(row.key, (inside - row.offset) / row.size, y)
        return true
    }

    fun anchorGrid(grid: LazyGridState, x: Float, y: Float): Boolean {
        anchor = null
        val info = grid.layoutInfo
        val inside = y + info.viewportStartOffset
        val row = info.visibleItemsInfo.filter { it.index >= (headerCount ?: 0) }
            .minByOrNull { abs(it.offset.y + it.size.height / 2 - inside) + abs(it.offset.x + it.size.width / 2 - x) }
            ?: return false
        if (inside !in (row.offset.y - 16f)..(row.offset.y + row.size.height + 16f)) return false
        anchor = PinchAnchor(row.key, ((inside - row.offset.y) / row.size.height.coerceAtLeast(1)).coerceIn(0f, 1f), y)
        gridIndex = row.index
        return true
    }
    private var gridIndex = 0

    suspend fun followGrid(grid: LazyGridState) {
        val point = anchor ?: return
        withFrameNanos { }
        if (gridIndex >= grid.layoutInfo.totalItemsCount) return
        if (grid.layoutInfo.visibleItemsInfo.none { it.key == point.key }) {
            grid.scrollToItem(gridIndex, -point.screenY.roundToInt())
        }
        val info = grid.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == point.key } ?: return
        val error = row.offset.y - info.viewportStartOffset + point.fraction * row.size.height - point.screenY
        if (abs(error) >= .5f) grid.scrollBy(error)
    }

    suspend fun followAnchor(list: LazyListState) {
        val point = anchor ?: return
        withFrameNanos { }
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == point.key } ?: return
        val error = row.offset - info.viewportStartOffset + point.fraction * row.size - point.screenY
        if (abs(error) >= .5f) list.scrollBy(error)
    }
}

@Composable
internal fun Modifier.songZoom(list: LazyListState, zoom: SongZoom, enabled: Boolean, onSize: (Int) -> Unit): Modifier {
    return densityGesture(list, zoom, enabled, onSize, { _, y -> zoom.anchorAt(list, y) },
        { zoom.anchorAt(list, list.layoutInfo.viewportSize.height / 2f) }, { zoom.followAnchor(list) })
}

@Composable
internal fun Modifier.gridZoom(grid: LazyGridState, zoom: SongZoom, enabled: Boolean, onSize: (Int) -> Unit): Modifier =
    densityGesture(grid, zoom, enabled, onSize, { x, y -> zoom.anchorGrid(grid, x, y) }, {
        val size = grid.layoutInfo.viewportSize
        zoom.anchorGrid(grid, size.width / 2f, size.height / 2f)
    }, { zoom.followGrid(grid) })

@Composable
private fun Modifier.densityGesture(list: Any, zoom: SongZoom, enabled: Boolean, onSize: (Int) -> Unit,
    anchor: (Float, Float) -> Boolean, center: () -> Unit, follow: suspend () -> Unit): Modifier {
    if (!enabled) return this
    val commit by rememberUpdatedState(onSize)
    LaunchedEffect(zoom, list) {
        snapshotFlow { zoom.height }.collect {
            // A user drag can cancel scrollBy through MutatorMutex. Keep that
            // cancellation local to this frame, not the lifetime of the listener.
            launch { follow() }.join()
        }
    }
    val smaller = stringResource(R.string.row_decrease)
    val larger = stringResource(R.string.row_increase)
    fun step(by: Int): Boolean {
        val index = songHeights.indexOf(closestSongHeight(zoom.height)) + by
        val next = songHeights.getOrNull(index) ?: return false
        center()
        zoom.height = next.toFloat()
        commit(next)
        return true
    }
    return semantics {
        customActions = listOf(CustomAccessibilityAction(smaller) { step(-1) },
            CustomAccessibilityAction(larger) { step(1) })
    }.pointerInput(list, zoom) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (first.position.x >= size.width - 48.dp.toPx()) return@awaitEachGesture
            var tracking = false
            var scaling = false
            var released = false
            var distance = 0f
            var factor = 1f
            val initial = zoom.height
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Compose marks the synthetic up events of ACTION_CANCEL as consumed.
                    if (event.changes.any { it.isConsumed }) break
                    val down = event.changes.filter { it.pressed }
                    if (down.size < 2) {
                        if (tracking) event.changes.forEach { it.consume() }
                        if (down.isEmpty()) {
                            released = true
                            break
                        }
                        continue
                    }
                    if (!tracking) {
                        if (down.any { it.position.x >= size.width - 48.dp.toPx() }) break
                        // On the second finger's first event calculateCentroidSize()
                        // ignores that new pointer. Measure the actual pair here.
                        val firstPoint = down[0].position
                        val secondPoint = down[1].position
                        if (!anchor((firstPoint.x + secondPoint.x) / 2f, (firstPoint.y + secondPoint.y) / 2f)) break
                        distance = (firstPoint - secondPoint).getDistance().coerceAtLeast(1f) / 2f
                        tracking = true
                    }
                    // Only claim two-pointer gestures. One finger still belongs to the
                    // row, LazyColumn, parent pager or the separate alphabet rail.
                    event.changes.forEach { it.consume() }
                    factor *= event.calculateZoom()
                    if (!scaling && abs(factor - 1f) * distance >= viewConfiguration.touchSlop) scaling = true
                    if (scaling) zoom.height = (initial * factor).coerceIn(48f, 88f)
                }
            } finally {
                if (scaling && !released) zoom.height = initial
            }
            if (scaling && released) {
                val snapped = closestSongHeight(zoom.height)
                zoom.height = snapped.toFloat()
                if (snapped.toFloat() != initial) commit(snapped)
            }
        }
    }
}

@Composable
internal fun LibraryDisplayOptions(model: MainViewModel) {
    val style = LocalStyleSettings.current.visual
    val metrics = songMetrics(closestSongHeight(style.songRowHeight.toFloat()).toFloat())
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppearanceHeading(stringResource(R.string.song_density))
        SwitchRow(stringResource(R.string.pinch_song_rows), stringResource(R.string.pinch_song_rows_hint),
            style.pinchSongRows, true, "pinch-song-rows") { enabled -> model.editVisual { it.copy(pinchSongRows = enabled) } }
        CompositionLocalProvider(LocalStylePage provides StylePage.SONGS) {
            Row(Modifier.fillMaxWidth().heightIn(min = metrics.height.dp).padding(horizontal = 10.dp)
                .padding(vertical = metrics.inset).testTag("song-density-preview"), verticalAlignment = Alignment.CenterVertically) {
                SongRank(1, songRankStyle(10, metrics.font), "preview-number")
                Artwork(null, model.covers, metrics.cover.dp)
                SongLabels("Semplice", stringResource(R.string.song_preview_subtitle), metrics.font,
                    Modifier.weight(1f).padding(start = 10.dp))
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { GlyphIcon(Glyph.More) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            songHeights.indices.forEach { index ->
                val height = songHeights[index]
                ChoicePill(stringResource(sizes[index]), metrics.height == height.toFloat(), {
                    model.editVisual { it.copy(songRowHeight = height) }
                }, Modifier.testTag("song-density-$height"))
            }
        }
        SmallAction({ model.editVisual { it.copy(songRowHeight = 65) } },
            Modifier.align(Alignment.End).testTag("song-density-reset")) { ScriptText(stringResource(R.string.song_density_reset)) }
        SwitchRow(stringResource(R.string.library_pinch), stringResource(R.string.library_pinch_detail),
            style.pinchLibrary, true, "pinch-library") { v -> model.editVisual { it.copy(pinchLibrary = v) } }
        SmallAction({ model.editVisual { it.copy(libraryDensities = emptyMap()) } }, Modifier.align(Alignment.End)) {
            ScriptText(stringResource(R.string.library_reset_zoom))
        }
        AppearanceHeading(stringResource(R.string.playlist_header_style))
        val labels = listOf(R.string.playlist_header_side, R.string.playlist_header_center, R.string.playlist_header_banner)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.indices.forEach { index ->
                val header = PlaylistHeader.entries[index]
                ChoicePill(stringResource(labels[index]), style.playlistHeader == header, {
                    model.editVisual { it.copy(playlistHeader = header) }
                }, Modifier.testTag("playlist-header-" + header.name))
            }
        }
    }
}
