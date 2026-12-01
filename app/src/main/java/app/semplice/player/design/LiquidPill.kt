// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package app.semplice.player.design

// Animation adapted from Melox's DampedDragAnimation, itself adapted from
// Kyant0/AndroidLiquidGlass (Apache-2.0). Semplice changes gesture arbitration,
// keeps preview separate from the selected route, and supports an opaque fallback.

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.time.TimeSource

@Stable
internal class DampedNavPill(
    private val scope: CoroutineScope,
    initialTab: Tab,
) {
    private val positionSpec = spring(1f, 1000f, 0.001f)
    private val rubberBandSpec = spring(1f, 300f, 0.001f)
    private val pressSpec = spring(1f, 1000f, 0.001f)
    private val scaleXSpec = spring(0.6f, 250f, 0.001f)
    private val scaleYSpec = spring(0.7f, 250f, 0.001f)
    private val position = Animatable(initialTab.ordinal.toFloat(), 0.001f)
    private val rubberBand = Animatable(0f, 0.001f)
    private val progress = Animatable(0f, 0.001f)
    private val scaleX = Animatable(1f, 0.001f)
    private val scaleY = Animatable(1f, 0.001f)
    private val velocityTracker = VelocityTracker()
    private val stretchVelocity = mutableFloatStateOf(0f)
    private val contact = mutableStateOf<Offset?>(null)
    private val startMark = TimeSource.Monotonic.markNow()

    private var positionJob: Job? = null
    private var bandJob: Job? = null
    private var pressJob: Job? = null
    private var releaseJob: Job? = null
    private var lastTarget = initialTab.ordinal.toFloat()

    val value: Float get() = position.value
    val pressProgress: Float get() = progress.value.coerceIn(0f, 1f)
    val contactPoint: Offset? get() = contact.value
    val panelOffset: Float get() = rubberBand.value
    val stretchX: Float get() = scaleX.value / (1f - (abs(stretchVelocity.floatValue) * 0.075f).coerceAtMost(.2f))
    val stretchY: Float get() = scaleY.value * (1f - (abs(stretchVelocity.floatValue) * .025f).coerceAtMost(.2f))

    fun press(point: Offset? = null) {
        releaseJob?.cancel()
        pressJob?.cancel()
        velocityTracker.resetTracking()
        stretchVelocity.floatValue = 0f
        contact.value = point
        pressJob = scope.launch {
            launch { progress.animateTo(1f, pressSpec) }
            launch { scaleX.animateTo(78f / 56f, scaleXSpec) }
            launch { scaleY.animateTo(78f / 56f, scaleYSpec) }
        }
    }

    fun preview(value: Float, dragFraction: Float, point: Offset) {
        contact.value = point
        moveTo(value)
        bandJob?.cancel()
        bandJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            rubberBand.snapTo(dragFraction.sign * EaseOut.transform(abs(dragFraction).coerceIn(0f, 1f)))
        }
    }

    fun settle(tab: Tab) {
        moveTo(tab.ordinal.toFloat())
        bandJob?.cancel()
        bandJob = scope.launch { rubberBand.animateTo(0f, rubberBandSpec) }
        releaseJob?.cancel()
        releaseJob = scope.launch {
            withFrameMillis { }
            val threshold = Tab.entries.lastIndex * 0.025f
            snapshotFlow { abs(value - lastTarget) }.first { it < threshold }
            pressJob?.cancel()
            stretchVelocity.floatValue = 0f
            launch { progress.animateTo(0f, pressSpec) }
            launch { scaleX.animateTo(1f, scaleXSpec) }
            launch { scaleY.animateTo(1f, scaleYSpec) }
        }
    }

    fun switchTo(tab: Tab) {
        if (lastTarget == tab.ordinal.toFloat()) return
        press()
        settle(tab)
    }

    private fun moveTo(target: Float) {
        if (lastTarget == target) return
        lastTarget = target
        positionJob?.cancel()
        positionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            position.animateTo(target, positionSpec) {
                velocityTracker.addPosition(startMark.elapsedNow().inWholeMilliseconds, Offset(value, 0f))
                stretchVelocity.floatValue = velocityTracker.calculateVelocity().x / Tab.entries.lastIndex
            }
            stretchVelocity.floatValue = 0f
        }
    }
}

internal fun pillPreview(origin: Int, displacement: Float, tabWidth: Float, count: Int): Float =
    (origin + displacement / tabWidth).coerceIn(0f, (count - 1).toFloat())

internal fun pillDestination(preview: Float, count: Int): Int = preview.roundToInt().coerceIn(0, count - 1)

/** Observe the selected tab's press without stealing either a regular tap or its semantics. */
internal fun Modifier.dragLiquidPill(
    pill: DampedNavPill,
    direction: LayoutDirection,
    active: State<Tab>,
    onTab: State<(Tab) -> Unit>,
): Modifier = pointerInput(pill, direction) {
    val logicalDirection = if (direction == LayoutDirection.Ltr) 1f else -1f
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val count = Tab.entries.size
        val tabWidth = size.width.toFloat() / count
        if (tabWidth <= 0f || size.height <= 0) return@awaitEachGesture
        val origin = active.value
        val logicalX = if (logicalDirection > 0) down.position.x else size.width - down.position.x
        if (logicalX !in (origin.ordinal * tabWidth)..((origin.ordinal + 1) * tabWidth)) return@awaitEachGesture

        pill.press(Offset(down.position.x / size.width, down.position.y / size.height))
        var lastPreview = origin.ordinal.toFloat()
        var committed: Tab? = null
        var dragging = false
        try {
            // Let the child selectable receive the initial down, then claim movement only after slop.
            awaitPointerEvent(PointerEventPass.Final)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed || active.value != origin) break
                if (event.changes.any { it.id != down.id && it.pressed }) {
                    event.changes.forEach { it.consume() }
                    break
                }
                if (!change.pressed) {
                    if (dragging) {
                        change.consume()
                        committed = Tab.entries[pillDestination(lastPreview, count)]
                        if (committed != origin) onTab.value(committed)
                    }
                    break
                }
                val delta = change.position - down.position
                val vertical = abs(delta.y)
                val horizontal = abs(delta.x)
                if (vertical > size.height * 1.5f ||
                    (!dragging && vertical > viewConfiguration.touchSlop && vertical > horizontal)
                ) {
                    change.consume()
                    break
                }
                if (dragging || horizontal > viewConfiguration.touchSlop) {
                    dragging = true
                    change.consume()
                    lastPreview = pillPreview(origin.ordinal, delta.x * logicalDirection, tabWidth, count)
                    pill.preview(lastPreview, delta.x / size.width,
                        Offset(change.position.x / size.width, change.position.y / size.height))
                }
                val afterTab = awaitPointerEvent(PointerEventPass.Final)
                if (!dragging && afterTab.changes.any { it.id == down.id && it.isConsumed }) break
            }
        } finally {
            pill.settle(committed ?: active.value)
        }
    }
}
