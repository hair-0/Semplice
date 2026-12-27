package app.semplice.player.design

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive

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

private fun ScrollState.contentStart(rtl: Boolean): Int = if (rtl) maxValue - value else value
private data class TabContact(val viewportX: Float, val speed: Float, val force: Float)

/** Select on release. A swipe away from the active pill pans overflowing labels as usual. */
@Composable
internal fun BubbleTabs(labels: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val rects = remember(labels) { mutableStateMapOf<Int, SegmentBounds>() }
    val ordered by remember(rects) { derivedStateOf { rects.values.sortedBy { it.left } } }
    val scroll = rememberScrollState()
    val style = LocalStyleSettings.current.visual
    val animated = style.pageMotion && LocalRenderPolicy.current.animations
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val view = LocalView.current
    val select = rememberUpdatedState(onSelect)
    val feedback = rememberUpdatedState(style.tabHaptics)
    var contact by remember(labels) { mutableStateOf<TabContact?>(null) }
    val target = rects[selected]
    val margin = with(density) { 4.dp.roundToPx() }
    val active = contact
    val cursor = active?.let { it.viewportX + scroll.contentStart(rtl) - margin }
    val indicator = cursor?.let { segmentPreview(ordered, it) } ?: target
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = constraints.maxWidth
        LaunchedEffect(target, scroll.maxValue, viewport, rtl, active != null) {
            if (active != null || target == null || scroll.maxValue == Int.MAX_VALUE || scroll.maxValue == 0) return@LaunchedEffect
            val start = if (rtl) viewport + scroll.maxValue - target.left - target.width - 2 * margin else target.left
            val end = start + target.width + 2 * margin
            if (start < scroll.value || end > scroll.value + viewport) {
                val to = (start + (end - start - viewport) / 2).coerceIn(0, scroll.maxValue)
                if (animated) scroll.animateScrollTo(to) else scroll.scrollTo(to)
            }
        }
        val edge = with(density) { 32.dp.toPx() }.coerceAtMost(viewport / 3f)
        val side = when {
            active == null || scroll.maxValue == 0 -> 0
            active.viewportX < edge -> -1
            active.viewportX > viewport - edge -> 1
            else -> 0
        }
        LaunchedEffect(side, rtl, viewport, scroll) {
            if (side == 0) return@LaunchedEffect
            val delta = with(density) { 280.dp.toPx() } * side * (if (rtl) -1 else 1)
            var last = withFrameNanos { it }
            while (isActive && contact != null) {
                val now = withFrameNanos { it }
                val amount = delta * (now - last).coerceIn(0, 50_000_000L) * 1e-9f
                if (amount != 0f && scroll.scrollBy(amount) == 0f) break
                last = now
            }
        }
        val min = if (constraints.hasBoundedWidth) ((maxWidth - 8.dp) / labels.size).coerceAtLeast(48.dp) else 48.dp
        val drag = if (!enabled || labels.size < 2) Modifier else Modifier.pointerInput(labels, selected, rtl, viewport, margin) {
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                val original = ordered
                val bounds = size
                if (original.size != labels.size || scroll.maxValue == Int.MAX_VALUE) return@awaitEachGesture
                val first = segmentAt(original, down.position.x) ?: return@awaitEachGesture
                if (scroll.maxValue > 0 && first.index != selected) return@awaitEachGesture
                val initial = down.position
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
                        if (lastTab != tab.index) {
                            if (feedback.value && point.uptimeMillis - tickTime >= 45L) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                tickTime = point.uptimeMillis
                            }
                            lastTab = tab.index
                        }
                        if (!point.pressed) {
                            if (lastTab != selected) select.value(lastTab)
                            break
                        }
                        speed = pillVelocity(speed, (point.position.x - lastX) / tab.width.coerceAtLeast(1),
                            point.uptimeMillis - lastTime)
                        lastX = point.position.x
                        lastTime = point.uptimeMillis
                        val force = if (initialSensor != null && point.pressure.isFinite())
                            (.45f + (point.pressure - initialSensor) * .8f).coerceIn(.1f, 1f) else .45f
                        contact = TabContact(point.position.x + margin - scroll.contentStart(rtl), speed, force)
                    }
                } finally {
                    contact = null
                }
            }
        }
        Box(Modifier.horizontalScroll(scroll).controlBubble().padding(horizontal = 4.dp)) {
            if (indicator != null) {
                val spec = if (animated && active == null)
                    spring<Int>(dampingRatio = .87f, stiffness = 620f) else snap()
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
                    }.controlBubble(strong = true, lightweight = true)
                    .background(LocalDecorativeAccent.current.copy(alpha = .14f), CircleShape))
            }
            Row(Modifier.selectableGroup().testTag("bubble-tabs").then(drag)) {
                labels.forEachIndexed { index, text ->
                    Box(Modifier.widthIn(min = min).heightIn(min = 48.dp).onPlaced {
                        rects[index] = SegmentBounds(index, it.positionInParent().x.roundToInt(), it.size.width)
                    }.clip(CircleShape).selectable(index == selected, enabled = enabled, role = Role.Tab) {
                        if (index != selected) onSelect(index)
                    }.padding(horizontal = 11.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        ScriptText(text, style = MaterialTheme.typography.button, maxLines = 1)
                    }
                }
            }
        }
    }
}
