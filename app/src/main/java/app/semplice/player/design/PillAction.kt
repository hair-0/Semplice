package app.semplice.player.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A control samples the wallpaper only. Repeated row icons use the same rim without a blur layer. */
@Composable
internal fun Modifier.controlBubble(source: MutableInteractionSource? = null, enabled: Boolean = true,
                                    strong: Boolean = false, lightweight: Boolean = false): Modifier {
    val colors = MaterialTheme.colors
    val accent = LocalDecorativeAccent.current
    val style = LocalStyleSettings.current
    val glass = LocalGlassEnabled.current
    val pressed = source?.collectIsPressedAsState()?.value == true
    val target = if (pressed && enabled) 1f else 0f
    val down = if (style.visual.pageMotion)
        animateFloatAsState(target, spring(.78f, 850f), label = "bubble press").value else 0f
    val rim = if (colors.isLight) Color.White.copy(.85f) else Color.White.copy(.36f)
    val tint = (if (strong) .24f else .095f) + down * .12f
    val base = if (glass && !lightweight && !style.visual.efficientGlass)
        Modifier.glassMaterial(CircleShape, style.material, .62f, LocalWallpaperLayers.current)
    else Modifier.background(colors.surface.copy(if (glass) .50f else 1f), CircleShape)
    return graphicsLayer {
        scaleX = 1f + .028f * down
        scaleY = 1f - .045f * down
        alpha = if (enabled) 1f else .54f
    }.then(base).clip(CircleShape)
        .background(accent.copy(alpha = tint))
        .then(if (glass) Modifier
            .background(Brush.verticalGradient(listOf(rim.copy(alpha = .13f + .12f * down),
                Color.Transparent, accent.copy(alpha = .045f))))
            .border(1.dp, Brush.verticalGradient(listOf(rim, accent.copy(alpha = .14f), rim.copy(alpha = .25f))), CircleShape)
        else Modifier)
}

@Composable
internal fun PillAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    TextButton(onClick, modifier.heightIn(min = 48.dp).controlBubble(source, enabled, primary),
        enabled = enabled, shape = CircleShape, interactionSource = source,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colors.onSurface),
        contentPadding = PaddingValues(horizontal = if (primary) 15.dp else 12.dp, vertical = 6.dp), content = content)
}

/** Keep the original text-button footprint in dense toolbars and editors. */
@Composable
internal fun SmallAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                         content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    TextButton(onClick, modifier.padding(horizontal = 2.dp).controlBubble(source, enabled, lightweight = true),
        enabled = enabled, shape = CircleShape, interactionSource = source,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colors.onSurface),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), content = content)
}

private data class SegmentBounds(val left: Int, val width: Int)

/** One indicator for a group of mutually exclusive choices. Natural widths support large text and RTL. */
@Composable
internal fun BubbleTabs(labels: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val rects = remember(labels) { mutableStateMapOf<Int, SegmentBounds>() }
    val scroll = rememberScrollState()
    val target = rects[selected]
    val animated = LocalStyleSettings.current.visual.pageMotion
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = constraints.maxWidth
        LaunchedEffect(target, scroll.maxValue, viewport, rtl) {
            if (target == null || scroll.maxValue == Int.MAX_VALUE || scroll.maxValue == 0) return@LaunchedEffect
            val margin = with(density) { 4.dp.roundToPx() }
            val start = if (rtl) viewport + scroll.maxValue - target.left - target.width - 2 * margin else target.left
            val end = start + target.width + 2 * margin
            if (start < scroll.value || end > scroll.value + viewport) {
                val to = (start + (end - start - viewport) / 2).coerceIn(0, scroll.maxValue)
                if (animated) scroll.animateScrollTo(to) else scroll.scrollTo(to)
            }
        }
        val min = ((maxWidth - 8.dp) / labels.size).coerceAtLeast(48.dp)
        Box(Modifier.horizontalScroll(scroll).controlBubble().padding(horizontal = 4.dp)) {
            if (target != null) {
                val x = if (animated) animateIntAsState(target.left, spring(.82f, 540f), label = "tab x").value else target.left
                val width = if (animated) animateIntAsState(target.width, spring(.8f, 540f), label = "tab width").value else target.width
                Box(Modifier.align(AbsoluteAlignment.CenterLeft).absoluteOffset { IntOffset(x, 0) }
                    .width(with(density) { width.coerceAtLeast(1).toDp() }).height(40.dp)
                    .controlBubble(strong = true, lightweight = true)
                    .background(LocalDecorativeAccent.current.copy(alpha = .14f), CircleShape))
            }
            Row(Modifier.selectableGroup()) {
                labels.forEachIndexed { index, text ->
                    Box(Modifier.widthIn(min = min).heightIn(min = 48.dp).onPlaced {
                        rects[index] = SegmentBounds(it.positionInParent().x.roundToInt(), it.size.width)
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

@Composable
internal fun FoldPill(label: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillAction(onClick, modifier) {
        ScriptText(label, Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        GlyphIcon(if (expanded) Glyph.Up else Glyph.Down, size = 18.dp)
    }
}
