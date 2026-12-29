package app.semplice.player.design

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SegmentBounds(val index: Int, val left: Int, val width: Int) {
    val center get() = left + width * .5f
}

/** Physical coordinates also work for right-to-left and unequal label widths. */
internal fun segmentAt(bounds: List<SegmentBounds>, x: Float, previous: Int? = null): SegmentBounds? {
    if (!x.isFinite() || bounds.isEmpty()) return null
    val old = bounds.firstOrNull { it.index == previous }
    if (old != null && x >= old.left - old.width * .045f && x <= old.left + old.width * 1.045f) return old
    return bounds.firstOrNull { x >= it.left && x < it.left + it.width }
        ?: bounds.minByOrNull { abs(it.center - x) }
}

internal fun segmentPreview(bounds: List<SegmentBounds>, x: Float): SegmentBounds? {
    if (!x.isFinite() || bounds.isEmpty()) return null
    val before = bounds.lastOrNull { it.center <= x } ?: return bounds.first()
    val after = bounds.firstOrNull { it.center > x } ?: return bounds.last()
    val fraction = ((x - before.center) / (after.center - before.center).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val width = before.width + (after.width - before.width) * fraction
    return SegmentBounds(if (fraction < .5f) before.index else after.index, (x - width * .5f).roundToInt(),
        width.roundToInt().coerceAtLeast(1))
}

private data class TabContact(val x: Float, val speed: Float, val force: Float)

/** Use a second line of tabs instead of clipping, shrinking type or hiding actions offscreen.
 * Rebalance the last row when a greedy split would strand a short label. */
internal fun tabRows(widths: List<Int>, available: Int): List<IntRange> {
    if (widths.isEmpty()) return emptyList()
    val room = available.coerceAtLeast(1)
    val rows = mutableListOf<IntRange>()
    var start = 0
    var filled = 0
    for ((index, width) in widths.withIndex()) {
        val size = width.coerceIn(1, room)
        if (index > start && size > room - filled) {
            rows.add(start until index)
            start = index
            filled = 0
        }
        filled += size
    }
    rows.add(start..widths.lastIndex)
    for (i in rows.lastIndex downTo 1) {
        val left = rows[i - 1]
        val right = rows[i]
        if (right.count() + 1 < left.count() && (left.last..right.last).sumOf { widths[it].toLong() } <= room) {
            rows[i - 1] = left.first until left.last
            rows[i] = left.last..right.last
        }
    }
    return rows
}

internal enum class TabAppearance { PILL, PLAYLIST, DISCOVER }

@Composable
internal fun BubbleTabs(labels: List<String>, selected: Int, enabled: Boolean = true,
                        itemTag: ((Int) -> String)? = null, framed: Boolean = false,
                        appearance: TabAppearance = TabAppearance.PILL, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val button = MaterialTheme.typography.button
    val type = button.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        fontSize = if (appearance == TabAppearance.DISCOVER) button.fontSize * (16f / 14f) else button.fontSize)
    val density = LocalDensity.current
    val widths = remember(measurer, labels, type, density) {
        labels.map { text ->
            val width = measurer.measure(text, type, maxLines = 1, softWrap = false).size.width
            with(density) { (width + 14.dp.roundToPx()).coerceAtLeast(48.dp.roundToPx()) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("bubble-tabs").selectableGroup()) {
        val inset = if (framed) 4.dp else 0.dp
        val available = (constraints.maxWidth - 2 * with(density) { inset.roundToPx() }).coerceAtLeast(1)
        val rows = remember(widths, available) { tabRows(widths, available) }
        // Frame the group once, including all wrapped rows. The selection already
        // has 4 dp of vertical clearance, so only reserve space at the two ends.
        val frame = if (framed) Modifier.testTag("bubble-tab-frame")
            .controlSurface(if (rows.size == 1) CircleShape else RoundedCornerShape(24.dp))
            .padding(horizontal = inset) else Modifier
        Column(frame, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (indices in rows) key(indices) {
                TabStrip(labels, widths, indices, available, selected, enabled, itemTag, appearance, type.fontSize, onSelect)
            }
        }
    }
}

@Composable
private fun TabStrip(labels: List<String>, widths: List<Int>, indices: IntRange, available: Int, selected: Int,
                     enabled: Boolean, itemTag: ((Int) -> String)?, appearance: TabAppearance,
                     fontSize: androidx.compose.ui.unit.TextUnit, onSelect: (Int) -> Unit) {
    val rects = remember(labels, indices, available, widths) { mutableStateMapOf<Int, SegmentBounds>() }
    val underline = appearance == TabAppearance.PLAYLIST
    val textWidths = remember(rects) { mutableStateMapOf<Int, Int>() }
    val ordered by remember(rects) { derivedStateOf { rects.values.sortedBy { it.left } } }
    val style = LocalStyleSettings.current.visual
    val animated = style.pageMotion && LocalRenderPolicy.current.animations
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val view = LocalView.current
    val select = rememberUpdatedState(onSelect)
    val feedback = rememberUpdatedState(style.tabHaptics)
    var contact by remember(rects) { mutableStateOf<TabContact?>(null) }
    val active = contact
    val indicator = active?.let { segmentPreview(ordered, it.x) } ?: rects[selected]
    val drag = if (!enabled || labels.size < 2) Modifier else Modifier.pointerInput(rects, selected, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val original = ordered
            val bounds = size
            if (original.size != indices.count()) return@awaitEachGesture
            val first = segmentAt(original, down.position.x) ?: return@awaitEachGesture
            val initial = down.position
            contact = TabContact(first.center, 0f, .45f)
            val initialSensor = down.pressure.takeIf { it.isFinite() && it > 0f }
            var lastX = initial.x
            var lastTime = down.uptimeMillis
            var tickTime = -100L
            var lastTab = first.index
            var speed = 0f
            var dragging = false
            try {
                awaitPointerEvent(PointerEventPass.Final)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (point.isConsumed) break
                    val dx = point.position.x - initial.x
                    val dy = point.position.y - initial.y
                    if (!dx.isFinite() || !dy.isFinite() || event.changes.any { it.id != down.id && it.pressed } ||
                        bounds != size || original != ordered || abs(dy) > bounds.height * 1.5f) {
                        event.changes.forEach { it.consume() }
                        break
                    }
                    if (!dragging && abs(dy) > viewConfiguration.touchSlop && abs(dy) > abs(dx)) break
                    if (!dragging && abs(dx) <= viewConfiguration.touchSlop) {
                        if (!point.pressed) break
                        continue
                    }
                    dragging = true
                    point.consume()
                    val tab = segmentAt(original, point.position.x, lastTab) ?: break
                    speed = pillVelocity(speed, (point.position.x - lastX) / tab.width.coerceAtLeast(1),
                        point.uptimeMillis - lastTime)
                    if (lastTab != tab.index) {
                        if (feedback.value && point.uptimeMillis - tickTime >= 45L) {
                            view.tabTick(speed)
                            tickTime = point.uptimeMillis
                        }
                        lastTab = tab.index
                    }
                    if (!point.pressed) {
                        if (lastTab != selected) select.value(lastTab)
                        break
                    }
                    lastX = point.position.x
                    lastTime = point.uptimeMillis
                    val force = if (initialSensor != null && point.pressure.isFinite())
                        (.45f + (point.pressure - initialSensor) * .8f).coerceIn(.1f, 1f) else .45f
                    contact = TabContact(point.position.x, speed, force)
                }
            } finally {
                contact = null
            }
        }
    }
    val accent = LocalDecorativeAccent.current
    val fill = remember(accent) { selectedPillFill(accent) }
    val current = indicator?.index ?: selected
    Box(Modifier.fillMaxWidth()) {
        if (indicator != null) {
            val spec = if (animated && active == null)
                spring<Int>(dampingRatio = .87f, stiffness = 620f) else snap()
            if (underline) {
                // Use the actual label width, including per-page type tweaks and fallback fonts.
                val target = textWidths[current]?.coerceAtMost(indicator.width) ?: 0
                val center = animateIntAsState(indicator.center.roundToInt(), spec, label = "underline center")
                val line = animateIntAsState(target, spec, label = "underline width")
                Box(Modifier.matchParentSize().padding(bottom = 5.dp).wrapContentSize(AbsoluteAlignment.BottomLeft)
                    .absoluteOffset { IntOffset(center.value - line.value / 2, 0) }
                    .width(with(density) { line.value.coerceIn(0, available).toDp() }).height(2.dp)
                    .background(accent, CircleShape).testTag("playlist-underline"))
            } else {
                val x = animateIntAsState(indicator.left, spec, label = "tab x")
                val width = animateIntAsState(indicator.width, spec, label = "tab width")
                // Measure against the actual row. Custom fonts may omit lineHeight or express it in em.
                Box(Modifier.matchParentSize().padding(vertical = 4.dp).wrapContentWidth(AbsoluteAlignment.Left)
                    .absoluteOffset { IntOffset(x.value, 0) }
                    .width(with(density) { width.value.coerceAtLeast(1).toDp() })
                    .graphicsLayer {
                        if (animated && active != null) {
                            scaleX = 1.02f + .048f * abs(active.speed)
                            scaleY = 1.04f + .044f * active.force - .05f * abs(active.speed)
                        }
                    }.then(when {
                        active != null -> Modifier.liquidRim(CircleShape, strong = true)
                            .border(1.dp, accent.copy(alpha = .58f), CircleShape)
                        appearance == TabAppearance.DISCOVER -> Modifier.background(fill, CircleShape)
                            .border(1.dp, lerp(fill, Color.White, .47f), CircleShape)
                        else -> Modifier.background(fill, CircleShape)
                    }))
            }
        }
        val spare = (available - indices.sumOf { widths[it] }).coerceAtLeast(0).toFloat() / indices.count()
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).then(drag)) {
            for (index in indices) {
                val tagged = if (itemTag == null) Modifier else Modifier.testTag(itemTag(index))
                Box(Modifier.weight(widths[index] + spare).fillMaxHeight().heightIn(min = 48.dp).onPlaced {
                    val bounds = SegmentBounds(index, it.positionInParent().x.roundToInt(), it.size.width)
                    if (rects[index] != bounds) rects[index] = bounds
                }.then(tagged).then(if (underline) Modifier else Modifier.clip(CircleShape)).glassTab(index == selected, enabled) {
                    if (index != selected) onSelect(index)
                }.padding(horizontal = 5.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    ScriptText(labels[index], style = MaterialTheme.typography.button, fontSize = fontSize,
                        modifier = if (underline) Modifier.onSizeChanged { textWidths[index] = it.width } else Modifier,
                        fontWeight = if (current == index) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                        color = when {
                            index != current -> MaterialTheme.colors.onSurface
                            underline || active != null -> accent
                            else -> Color.White
                        },
                        wallpaperShadow = index != current,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}
