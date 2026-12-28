package app.semplice.player.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.composed
import app.semplice.player.MainViewModel
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

internal val LocalSectionScale = staticCompositionLocalOf { 1f }
private val LocalOriginalDensity = staticCompositionLocalOf<Density?> { null }
private val LocalOwnZoom = staticCompositionLocalOf<MutableMap<Any, Rect>?> { null }

// A wallpaper crop owns its two-finger gestures. Do not zoom the settings text
// at the same time, even when the outer page observes the initial event pass.
internal fun Modifier.ownZoomGestures() = composed {
    val areas = LocalOwnZoom.current ?: return@composed this
    val id = remember { Any() }
    DisposableEffect(areas) { onDispose { areas.remove(id) } }
    onGloballyPositioned { areas[id] = it.boundsInWindow() }
}

private val factors = floatArrayOf(.85f, .92f, 1f, 1.10f, 1.20f)

// Retain the five stored indices. Explore adds one step at either end.
internal fun sectionFactor(index: Int) = when {
    index < 0 -> .75f
    index > factors.lastIndex -> 1.35f
    else -> factors[index]
}

internal fun zoomStep(start: Int, factor: Float, explore: Boolean = false): Int {
    val range = if (explore) -1..5 else factors.indices
    val scale = if (factor.isFinite() && factor > 0f) factor.coerceIn(.25f, 4f) else 1f
    return (start.coerceIn(range) + (ln(scale) / .19f).roundToInt()).coerceIn(range)
}

@Composable
internal fun SectionDensity(tab: Tab, model: MainViewModel, content: @Composable () -> Unit) {
    if (tab != Tab.Search && tab != Tab.Settings) { content(); return }
    val style = LocalStyleSettings.current.visual
    val index = if (tab == Tab.Search) style.exploreDensity.coerceIn(-1, 5) else style.settingsDensity.coerceIn(0, 4)
    var live by remember(tab, index) { mutableIntStateOf(index) }
    val density = LocalDensity.current
    val factor = sectionFactor(live)
    val enabled = style.pinchSections && WindowInsets.ime.getBottom(density) == 0
    val crops = remember { mutableMapOf<Any, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val touch = if (!enabled) Modifier else Modifier.pointerInput(tab, index) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (crops.values.any { (first.position + origin) in it }) return@awaitEachGesture
            var zoom = 1f
            var claimed = false
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.isConsumed }) break
                    val count = event.changes.count { it.pressed }
                    if (count < 2) {
                        if (claimed) {
                            event.changes.forEach { it.consume() }
                            released = true
                            break
                        }
                        val pointer = event.changes.firstOrNull { it.id == first.id && it.pressed } ?: break
                        // A one-finger swipe, reorder or slider drag already owns the gesture.
                        if ((pointer.position - first.position).getDistance() > viewConfiguration.touchSlop) break
                        continue
                    }
                    if (count != 2) break
                    zoom *= event.calculateZoom()
                    if (abs(zoom - 1f) > .05f) claimed = true
                    if (claimed) {
                        event.changes.forEach { it.consume() }
                        live = zoomStep(index, zoom, tab == Tab.Search)
                    }
                }
            } finally {
                val target = live
                if (!released) live = index
                else if (target != index) model.editVisual {
                    if (tab == Tab.Search) it.copy(exploreDensity = target) else it.copy(settingsDensity = target)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }.then(touch)) {
        CompositionLocalProvider(LocalOwnZoom provides crops, LocalOriginalDensity provides density, LocalSectionScale provides factor,
            LocalDensity provides Density(density.density, density.fontScale * factor)) { content() }
    }
}

@Composable
internal fun DialogDensity(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalOriginalDensity.current ?: LocalDensity.current),
        LocalSectionScale provides 1f, content = content)
}
