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
    private val pressureSpec = spring<Float>(.87f, 920f, .001f)
    private val dwell = Animatable(0f)
    private var firstPressure = 0f
    private var measured by mutableFloatStateOf(Float.NaN)
    private var brake by mutableFloatStateOf(0f)
    private val force get() = if (measured.isFinite()) measured else .30f + .55f * dwell.value
    private var dwellJob: Job? = null
    private val settleSpec = spring<Float>(1f - rebound * .004f, 930f, .002f)
    private var previewPosition by mutableStateOf<Float?>(null)
    private var band by mutableFloatStateOf(0f)
    private var contact by mutableStateOf<Offset?>(null)
    private var releaseJob: Job? = null
    private var pressJob: Job? = null
    private var velocityJob: Job? = null
    private var velocity by mutableFloatStateOf(0f)
    private var ripple by mutableStateOf(PillRipple())
    val drift get() = ripple.offset * pressProgress
    private var lastMove = 0L
    private var disposed = false
    val value get() = previewPosition ?: pagePosition()
    val pressProgress get() = if (animate) pressure.value.coerceIn(0f, 1f) else 0f
    val clear get() = if (animate) pressProgress else if (contact != null) 1f else 0f
    val compression get() = pressProgress * (.5f + .5f * force)
    val contactPoint get() = contact
    val panelOffset get() = band
    val impulse get() = velocity
    val stretchX get() = 1f + pressProgress * (.075f + .065f * force + .125f * abs(velocity) - .035f * brake - drift * .04f)
    fun stretchY(height: Float, width: Float, dp: Float) =
        pillScaleY(height, width, dp, pressProgress, force, impulse, brake)

    // Some devices always send 1.0. A changing signal, including movement
    // below touch slop, switches to the sensor without a discontinuity.
    fun sample(raw: Float) {
        if (!raw.isFinite() || raw <= 0f || !animate) return
        if (firstPressure <= 0f) firstPressure = raw
        if (!measured.isFinite() && abs(raw - firstPressure) < .015f) return
        val target = (.42f + (raw - firstPressure) / firstPressure.coerceAtLeast(.20f) * .65f +
            (raw.coerceAtMost(1.5f) - .6f) * .32f).coerceIn(0f, 1f)
        measured = force + (target - force) * .36f
    }

    fun followPage() {
        releaseJob?.cancel()
        velocityJob?.cancel()
        previewPosition = null
        velocity = 0f
        ripple = PillRipple()
        lastMove = 0L
        brake = 0f
        band = 0f
    }

    fun dispose() {
        disposed = true
        dwellJob?.cancel()
        pressJob?.cancel()
        releaseJob?.cancel()
        velocityJob?.cancel()
    }

    fun press(point: Offset, time: Long, sensor: Float) {
        followPage()
        firstPressure = sensor.takeIf { it.isFinite() && it > 0f } ?: 0f
        measured = Float.NaN
        dwellJob?.cancel()
        if (animate) dwellJob = scope.launch {
            dwell.snapTo(0f)
            dwell.animateTo(1f, spring(1f, 130f))
        }
        contact = point
        lastMove = time
        pressJob?.cancel()
        if (animate) pressJob = scope.launch { pressure.animateTo(1f, pressureSpec) }
    }

    fun preview(value: Float, movement: Float, dragFraction: Float, point: Offset, time: Long) {
        // Hit testing follows the finger. Only the rendered lens carries inertia.
        contact = point
        previewPosition = value
        val previous = velocity
        velocity = pillVelocity(previous, movement, time - lastMove)
        lastMove = time
        if (!animate) return
        ripple = ripple.kick(velocity - previous)
        brake = maxOf(brake, (if (previous * velocity < 0) abs(previous)
            else abs(previous) - abs(velocity)).coerceIn(0f, 1f))
        band = dragFraction.coerceIn(-1f, 1f)
        if (velocityJob?.isActive != true) velocityJob = scope.launch {
            var last = withFrameNanos { it }
            while (abs(velocity) > .003f || brake > .003f || ripple.moving) {
                val now = withFrameNanos { it }
                val ms = (now - last) * 1e-6f
                brake = (brake + abs(velocity) * .018f).coerceAtMost(1f) * exp(-ms / 96f)
                val before = velocity
                velocity *= exp(-ms / 84f)
                ripple = ripple.kick(velocity - before).advance(ms)
                last = now
            }
            velocity = 0f
            ripple = PillRipple()
            brake = 0f
        }
    }

    fun settle(tab: Tab?) {
        if (disposed) return
        dwellJob?.cancel()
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

// Closed form of a damped spring. A velocity change pulls the surface behind the
// touch, then it overshoots once or twice. Frame stalls cannot amplify the effect.
internal data class PillRipple(val offset: Float = 0f, val speed: Float = 0f) {
    val moving get() = abs(offset) > .002f || abs(speed) > .04f
    fun kick(change: Float) = copy(speed = (speed - 36f * change).coerceIn(-55f, 55f))
    fun advance(ms: Float): PillRipple {
        if (!ms.isFinite() || ms > 600f) return PillRipple()
        val t = ms.coerceAtLeast(0f) * .001f
        val damp = exp(-12f * t)
        val cos = kotlin.math.cos(32f * t)
        val sin = kotlin.math.sin(32f * t)
        val b = (speed + 12f * offset) / 32f
        val x = damp * (offset * cos + b * sin)
        return PillRipple(x.coerceIn(-1f, 1f), damp * 32f * (b * cos - offset * sin) - 12f * x)
    }
}

// The resting pill is inset 4dp on both sides. Match the actual scaled dock
// before adding the lift. Reserve 1dp of the 8dp gap below the mini-player.
internal fun pillScaleY(height: Float, barWidth: Float, dp: Float, press: Float,
                        force: Float, speed: Float, brake: Float): Float {
    if (!height.isFinite() || !barWidth.isFinite() || !dp.isFinite() ||
        !press.isFinite() || !force.isFinite() || !speed.isFinite() || !brake.isFinite() ||
        height <= 0f || barWidth <= 0f || dp <= 0f) return 1f
    val down = press.coerceIn(0f, 1f)
    val barGrowth = (height + 8f * dp) * (12f * dp / barWidth)
    // Keep 2dp of lift on each edge at full speed. Modulate only the space
    // remaining below the mini-player so high pressure never clips the response.
    val minimum = barGrowth + 12f * dp
    val range = (22f * dp - minimum).coerceIn(0f, 9f * dp)
    val motion = .58f * (1f - abs(speed).coerceAtMost(1f)) +
        .33f * force.coerceIn(0f, 1f) + .09f * brake.coerceIn(0f, 1f)
    val delta = (minimum + range * motion).coerceAtMost(22f * dp)
    return 1f + down * delta / height
}

internal fun pillVelocity(previous: Float, segments: Float, elapsedMs: Long): Float {
    if (!previous.isFinite() || !segments.isFinite()) return 0f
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
    haptic: State<(Float) -> Unit>,
): Modifier = pointerInput(pill, direction) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        val bounds = size
        val count = Tab.entries.size
        val tabWidth = size.width.toFloat() / count
        if (tabWidth <= 0f || size.height <= 0) return@awaitEachGesture
        val rtl = direction == LayoutDirection.Rtl
        fun at(x: Float) = pillAt(x, size.width.toFloat(), count, rtl)
        pill.press(Offset(down.position.x / size.width, down.position.y / size.height), down.uptimeMillis, down.pressure)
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
                if (!change.position.x.isFinite() || !change.position.y.isFinite() ||
                    size != bounds || event.changes.any { it.id != down.id && it.pressed } ||
                    pillDragEscaped(delta, bounds.height, viewConfiguration.touchSlop, dragging)) {
                    event.changes.forEach { it.consume() }
                    break
                }
                if (change.pressed) pill.sample(change.pressure)
                val horizontal = abs(delta.x)
                if (dragging || horizontal > viewConfiguration.touchSlop) {
                    dragging = true
                    change.consume()
                    val position = at(change.position.x)
                    pill.preview(position, position - lastPreview, delta.x / size.width,
                        Offset(change.position.x / size.width, change.position.y / size.height), change.uptimeMillis)
                    lastPreview = position
                    val next = if (change.pressed) pillHapticIndex(position, lastTick, count)
                        else pillDestination(position, count)
                    if (next != lastTick) {
                        if (change.uptimeMillis - lastEvent >= 45L) {
                            haptic.value(pill.impulse)
                            lastEvent = change.uptimeMillis
                        }
                        lastTick = next
                    }
                    if (!change.pressed) {
                        committed = Tab.entries[next]
                        onTab.value(committed)
                    }
                }
                if (!change.pressed) break
                val afterTab = awaitPointerEvent(PointerEventPass.Final)
                if (!dragging && afterTab.changes.any { it.id == down.id && it.isConsumed }) break
            }
        } finally {
            pill.settle(committed)
        }
    }
}
