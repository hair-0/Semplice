package app.semplice.player.design

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import app.semplice.player.data.WallpaperImage
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private data class Frame(val prefs: ThemeBackground?, val image: WallpaperImage?)

internal fun wallpaperNeighbor(origin: Int, position: Float, pages: Int): Int? = when {
    position > origin && origin + 1 < pages -> origin + 1
    position < origin && origin > 0 -> origin - 1
    else -> null
}

internal fun wallpaperFraction(origin: Int, target: Int, position: Float): Float =
    if (origin == target) 0f else ((position - origin) / (target - origin)).coerceIn(0f, 1f)

/**
 * At most two poster bitmaps are held by the stage. Keep the current layer painted until
 * the destination is decoded. A swipe drives alpha directly; taps use a short dissolve.
 */
@Composable
internal fun ScreenWallpaper(
    store: ThemeImages, current: ThemeBackground?, pages: List<ThemeBackground?>, dark: Boolean,
    pager: PagerState, inPager: Boolean, animatePages: Boolean, modifier: Modifier,
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycle == Lifecycle.State.RESUMED
    val canAnimate = animatePages && active
    val dragging by pager.interactionSource.collectIsDraggedAsState()
    var followSwipe by remember { mutableStateOf(false) }
    LaunchedEffect(dragging, pager.isScrollInProgress) {
        if (dragging) followSwipe = true
        else if (!pager.isScrollInProgress) followSwipe = false
    }
    val origin = pager.settledPage
    val side by remember(pager, origin, pages.size) {
        derivedStateOf { wallpaperNeighbor(origin, pager.currentPage + pager.currentPageOffsetFraction, pages.size) }
    }
    val swipe = if (inPager && canAnimate && (dragging || followSwipe)) side else null
    val targetIndex = when {
        swipe != null -> swipe
        inPager && canAnimate && pager.isScrollInProgress && !dragging && !followSwipe -> pager.targetPage
        else -> null
    }
    val requested = if (targetIndex != null) pages[targetIndex] else current
    val neighbours = remember(pages, origin) {
        listOfNotNull(pages.getOrNull(origin - 1), pages.getOrNull(origin + 1))
            .filter { it.asset != null && it.visibility > 0 && it != pages[origin] }.distinctBy { it.file }
    }
    LaunchedEffect(neighbours, active, inPager, pager.isScrollInProgress) {
        if (!active || !inPager || pager.isScrollInProgress || neighbours.isEmpty()) return@LaunchedEffect
        delay(300)
        for (prefs in neighbours) store.load(prefs)
    }

    var base by remember { mutableStateOf<Frame?>(null) }
    var overlay by remember { mutableStateOf<Frame?>(null) }
    var mix by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(requested, swipe, swipe?.let { origin }, canAnimate) {
        suspend fun fade(target: Float, duration: Int = 240) {
            if (mix == target) return
            val ms = (duration * abs(target - mix)).roundToInt().coerceAtLeast(1)
            if (canAnimate) animate(mix, target, animationSpec = tween(ms)) { v, _ -> mix = v }
            mix = target
        }
        if (base != null && base?.prefs == requested) {
            if (overlay != null) fade(0f)
            overlay = null
            return@LaunchedEffect
        }
        val next = overlay?.takeIf { it.prefs == requested } ?: run {
            val poster = if (requested?.asset != null && requested.visibility > 0)
                store.load(requested) else null
            Frame(requested, poster)
        }
        // In-place edits of a single wallpaper should update the preview directly.
        // A page swipe may use the same image with a different tint or blur, or
        // reverse a partly faded overlay, and still needs to blend.
        val editing = overlay == null && swipe == null && !pager.isScrollInProgress &&
            base?.prefs?.file == next.prefs?.file
        if (!canAnimate || base == null || editing) {
            base = next
            overlay = null
            mix = 0f
            return@LaunchedEffect
        }
        // Interrupted third destination: finish the nearer endpoint before replacing
        // the incoming bitmap. The flash of an empty or half-loaded page is avoided.
        val old = overlay
        if (old != null && old != next) {
            val finish = mix >= .5f
            fade(if (finish) 1f else 0f, duration = 90)
            if (finish) base = old
            mix = 0f
        }
        overlay = next
        if (swipe != null) {
            snapshotFlow { wallpaperFraction(origin, swipe, pager.currentPage + pager.currentPageOffsetFraction) }
                .collect { mix = it }
        } else {
            fade(1f)
            base = next
            overlay = null
            mix = 0f
        }
    }
    Box(modifier) {
        val frame = base
        Wallpaper(store, frame?.prefs, dark, Modifier.matchParentSize(), prepared = frame?.image)
        overlay?.let { pending ->
            Wallpaper(store, pending.prefs, dark, Modifier.matchParentSize().graphicsLayer { alpha = mix },
                prepared = pending.image, holdMotion = true)
        }
    }
}
