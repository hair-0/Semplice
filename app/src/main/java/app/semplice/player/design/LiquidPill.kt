// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package app.semplice.player.design

// Animation adapted from Melox's DampedDragAnimation, itself adapted from
// Kyant0/AndroidLiquidGlass (Apache-2.0). Semplice changes gesture arbitration,
// keeps preview separate from the selected route, and supports an opaque fallback.

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

@Stable
internal class DampedNavPill(
    private val scope: CoroutineScope,
    private val pagePosition: () -> Float,
    private val animate: Boolean,
    private val rebound: Int = 45,
) {
    private val pressure = Animatable(0f)
    private val pressureSpec = spring<Float>(1f, 1000f, .001f)
    private val settleSpec = spring<Float>(1f - rebound * .004f, 930f, .002f)
    private var previewPosition by mutableStateOf<Float?>(null)
    private var band by mutableFloatStateOf(0f)
    private var contact by mutableStateOf<Offset?>(null)
    private var releaseJob: Job? = null
    private var pressJob: Job? = null
    private var velocityJob: Job? = null
    private var velocity by mutableFloatStateOf(0f)
    private var lastMove = 0L
    private var disposed = false
    val value get() = previewPosition ?: pagePosition()
    val pressProgress get() = pressure.value.coerceIn(0f, 1f)
    val contactPoint get() = contact
    val panelOffset get() = band
    val impulse get() = velocity
    val stretchX get() = (1f + .105f * pressProgress) / (1f - .14f * abs(velocity))
    val stretchY get() = (1f + .085f * pressProgress) * (1f - .09f * abs(velocity))

    fun followPage() {
        releaseJob?.cancel()
        velocityJob?.cancel()
        previewPosition = null
        velocity = 0f
        lastMove = 0L
        band = 0f
    }

    fun dispose() {
        disposed = true
        pressJob?.cancel()
        releaseJob?.cancel()
        velocityJob?.cancel()
    }

    fun press(point: Offset, time: Long) {
        followPage()
        contact = point
        lastMove = time
        pressJob?.cancel()
        if (animate) pressJob = scope.launch { pressure.animateTo(1f, pressureSpec) }
    }

    fun preview(value: Float, movement: Float, dragFraction: Float, point: Offset, time: Long) {
        // Position tracks the pointer without a tween. Only material deformation lags.
        contact = point
        previewPosition = value
        if (!animate) return
        velocity = pillVelocity(velocity, movement, time - lastMove)
        lastMove = time
        band = dragFraction.coerceIn(-1f, 1f)
        if (velocityJob?.isActive != true) velocityJob = scope.launch {
            var last = withFrameNanos { it }
            while (abs(velocity) > .003f) {
                val now = withFrameNanos { it }
                velocity *= exp(-((now - last) * 1e-6f) / 84f)
                last = now
            }
            velocity = 0f
        }
    }

    fun settle(tab: Tab?) {
        if (disposed) return
        val from = previewPosition
        val originalBand = band
        pressJob?.cancel()
        releaseJob?.cancel()
        // A child click can take over the position animation. Release pressure independently.
        pressJob = scope.launch {
            if (animate) pressure.animateTo(0f, pressureSpec)
            contact = null
        }
        releaseJob = scope.launch {
            if (animate && from != null) {
                animate(0f, 1f, animationSpec = settleSpec) { fraction, _ ->
                    // On cancellation the pager may still be animating an earlier tap.
                    // Follow the moving page instead of snapping back to its old index.
                    val destination = tab?.ordinal?.toFloat() ?: pagePosition()
                    previewPosition = from + (destination - from) * fraction
                    band = originalBand * (1f - fraction)
                }
            }
            previewPosition = null
            band = 0f
        }
    }
}

internal fun pillVelocity(previous: Float, segments: Float, elapsedMs: Long): Float {
    val instant = (segments * 76f / elapsedMs.coerceAtLeast(1L)).coerceIn(-1f, 1f)
    return (previous * .32f + instant * .68f).coerceIn(-1f, 1f)
}

/** Map a physical contact to the centre of a tab, including drags starting away from selection. */
internal fun pillAt(x: Float, width: Float, count: Int, rtl: Boolean = false): Float {
    if (width <= 0f || count < 2 || !x.isFinite()) return 0f
    val tabWidth = width / count
    return pillPreview(0, (if (rtl) width - x else x) - tabWidth * .5f, tabWidth, count)
}

internal fun pillPreview(origin: Int, displacement: Float, tabWidth: Float, count: Int): Float =
    (origin + displacement / tabWidth).coerceIn(0f, (count - 1).toFloat())

internal fun pillDestination(preview: Float, count: Int): Int = preview.roundToInt().coerceIn(0, count - 1)

// Hysteresis prevents repeated ticks when a finger hovers on a boundary.
internal fun pillHapticIndex(position: Float, last: Int, count: Int): Int =
    if (abs(position - last) < .54f) last else pillDestination(position, count)

internal fun pillDragEscaped(delta: Offset, height: Int, slop: Float, dragging: Boolean): Boolean {
    val vertical = abs(delta.y)
    return vertical > height * 1.5f || (!dragging && vertical > slop && vertical > abs(delta.x))
}

/** Every tab can begin a drag. Ordinary taps and accessibility stay on the selectable children. */
internal fun Modifier.dragLiquidPill(
    pill: DampedNavPill,
    direction: LayoutDirection,
    onTab: State<(Tab) -> Unit>,
    haptic: State<() -> Unit>,
): Modifier = pointerInput(pill, direction) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        val bounds = size
        val count = Tab.entries.size
        val tabWidth = size.width.toFloat() / count
        if (tabWidth <= 0f || size.height <= 0) return@awaitEachGesture
        val rtl = direction == LayoutDirection.Rtl
        fun at(x: Float) = pillAt(x, size.width.toFloat(), count, rtl)
        pill.press(Offset(down.position.x / size.width, down.position.y / size.height), down.uptimeMillis)
        var lastPreview = at(down.position.x)
        var lastTick = pillDestination(lastPreview, count)
        var lastEvent = -100L
        var committed: Tab? = null
        var dragging = false
        try {
            // Let the child selectable receive the initial down, then claim movement only after slop.
            awaitPointerEvent(PointerEventPass.Final)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                val delta = change.position - down.position
                // Check the final pointer coordinates too. Android can coalesce a
                // quick flick into a single up event outside the navigation strip.
                if (size != bounds || event.changes.any { it.id != down.id && it.pressed } ||
                    pillDragEscaped(delta, bounds.height, viewConfiguration.touchSlop, dragging)) {
                    event.changes.forEach { it.consume() }
                    break
                }
                if (!change.pressed) {
                    if (dragging) {
                        change.consume()
                        committed = Tab.entries[pillDestination(at(change.position.x), count)]
                        // A tap animation may still be heading for another tab. The drag wins.
                        onTab.value(committed)
                    }
                    break
                }
                val horizontal = abs(delta.x)
                if (dragging || horizontal > viewConfiguration.touchSlop) {
                    dragging = true
                    change.consume()
                    val position = at(change.position.x)
                    val next = pillHapticIndex(position, lastTick, count)
                    if (next != lastTick) {
                        if (change.uptimeMillis - lastEvent >= 45L) {
                            haptic.value()
                            lastEvent = change.uptimeMillis
                        }
                        lastTick = next
                    }
                    pill.preview(position, position - lastPreview, delta.x / size.width,
                        Offset(change.position.x / size.width, change.position.y / size.height), change.uptimeMillis)
                    lastPreview = position
                }
                val afterTab = awaitPointerEvent(PointerEventPass.Final)
                if (!dragging && afterTab.changes.any { it.id == down.id && it.isConsumed }) break
            }
        } finally {
            pill.settle(committed)
        }
    }
}
