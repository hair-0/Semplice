// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package app.semplice.player.design

// Animation adapted from Melox's DampedDragAnimation, itself adapted from
// Kyant0/AndroidLiquidGlass (Apache-2.0). Semplice changes gesture arbitration,
// keeps preview separate from the selected route, and supports an opaque fallback.

import androidx.compose.animation.core.Animatable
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
import kotlin.math.roundToInt

@Stable
internal class DampedNavPill(
    private val scope: CoroutineScope,
    private val pagePosition: () -> Float,
    private val animate: Boolean,
) {
    private val pressure = Animatable(0f)
    private val settleSpec = androidx.compose.animation.core.tween<Float>(105)
    private var previewPosition by androidx.compose.runtime.mutableStateOf<Float?>(null)
    private var band by mutableFloatStateOf(0f)
    private var contact by mutableStateOf<Offset?>(null)
    private var releaseJob: Job? = null
    private var pressJob: Job? = null

    val value get() = previewPosition ?: pagePosition()
    val pressProgress get() = pressure.value
    val contactPoint get() = contact
    val panelOffset get() = band
    val stretchX get() = 1f + .14f * pressProgress
    val stretchY get() = 1f + .09f * pressProgress

    fun followPage() {
        releaseJob?.cancel()
        previewPosition = null
        band = 0f
    }

    fun press(point: Offset) {
        followPage()
        contact = point
        pressJob?.cancel()
        if (animate) pressJob = scope.launch { pressure.animateTo(1f, settleSpec) }
    }

    fun preview(value: Float, dragFraction: Float, point: Offset) {
        contact = point
        previewPosition = value
        band = if (animate) dragFraction.coerceIn(-1f, 1f) else 0f
    }

    fun settle(tab: Tab) {
        val from = previewPosition
        val originalBand = band
        pressJob?.cancel()
        releaseJob?.cancel()
        releaseJob = scope.launch {
            launch { if (animate) pressure.animateTo(0f, settleSpec) }
            if (animate && from != null) {
                androidx.compose.animation.core.animate(0f, 1f, animationSpec = settleSpec) { fraction, _ ->
                    previewPosition = from + (tab.ordinal - from) * fraction
                    band = originalBand * (1f - fraction)
                }
            }
            previewPosition = null
            band = 0f
            contact = null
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
