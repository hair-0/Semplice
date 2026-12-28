package app.semplice.player.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// During a display change Android can briefly measure the window at 0 x 0.
// Measuring a fill-width pager then skips every zero-width page up to the last
// one. Leave the existing page, offset and content alone until the view is sized.
internal fun Modifier.deferEmptyPagerMeasure() = layout { measurable, constraints ->
    if (constraints.maxWidth == 0 || constraints.maxHeight == 0) {
        layout(constraints.minWidth, constraints.minHeight) {}
    } else {
        val viewport = measurable.measure(constraints)
        layout(viewport.width, viewport.height) { viewport.place(0, 0) }
    }
}

// Foundation animates the scroll distance in pixels. A fractional entrance offset
// uses different units, so do not hold a pager unsettled for a sub-pixel tail.
private fun pageSpring(threshold: Float) = spring<Float>(dampingRatio = .95f, stiffness = 510f, visibilityThreshold = threshold)
internal fun pagerSpring() = pageSpring(.5f)

/** Animate only the live screen. Retaining outgoing destinations could keep permission
 * launchers, the audio session or a plugin callback alive after navigation. */
@Composable
internal fun Modifier.pageEntrance(destination: Any, forward: Boolean, vertical: Boolean = false): Modifier {
    val policy = LocalRenderPolicy.current
    val enabled = LocalStyleSettings.current.visual.pageMotion && policy.animations
    if (!enabled) return this
    val offset = remember { Animatable(0f) }
    var last by remember { mutableStateOf(destination) }
    LaunchedEffect(destination) {
        if (destination == last) return@LaunchedEffect
        last = destination
        // When interrupted, resume from the current displacement, without a second flash.
        if (abs(offset.value) < .08f) offset.snapTo(if (forward) 1f else -1f)
        offset.animateTo(0f, pageSpring(.001f))
    }
    return graphicsLayer {
        val distance = offset.value
        val magnitude = abs(distance).coerceIn(0f, 1f)
        if (!policy.efficient) {
            if (vertical) translationY = distance * 28.dp.toPx() else translationX = distance * 18.dp.toPx()
            scaleX = 1f - .012f * magnitude
            scaleY = scaleX
        }
        alpha = 1f - .22f * magnitude
    }
}
