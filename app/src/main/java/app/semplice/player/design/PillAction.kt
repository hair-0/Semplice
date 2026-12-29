package app.semplice.player.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

// The original accent is still used for the label when the finger clears the fill.
internal fun selectedPillFill(accent: Color): Color {
    val solid = accent.copy(alpha = 1f)
    if (contrastRatio(solid.luminance(), 1f) >= 4.5f) return solid
    var low = 0f
    var high = 1f
    repeat(9) {
        val mid = (low + high) * .5f
        if (contrastRatio(lerp(solid, Color.Black, mid).luminance(), 1f) >= 4.5f) high = mid else low = mid
    }
    return lerp(solid, Color.Black, high)
}

// A filled ripple would obscure the glass during a long press. Keyboard and pointer
// focus still need a visible indicator independent of the moving selection.
@Composable
private fun Modifier.focusRim(source: MutableInteractionSource): Modifier {
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    return if (focused || hovered) border(if (focused) 2.dp else 1.dp,
        controlInk(MaterialTheme.colors.onSurface).copy(alpha = if (focused) .9f else .5f), CircleShape)
    else this
}

@Composable
internal fun Modifier.glassTab(selected: Boolean, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return focusRim(source).selectable(selected, interactionSource = source, indication = null,
        enabled = enabled, role = Role.Tab, onClick = onClick)
}

/** Text actions share a clear outline. Only a full-size action samples the wallpaper. */
@Composable
internal fun Modifier.controlBubble(source: MutableInteractionSource? = null, enabled: Boolean = true,
                                    strong: Boolean = false, lightweight: Boolean = false): Modifier {
    val settings = LocalStyleSettings.current
    val policy = LocalRenderPolicy.current
    val pressed = source?.collectIsPressedAsState()?.value == true && enabled
    val down = animateFloatAsState(if (pressed && settings.visual.pageMotion && policy.animations) 1f else 0f,
        spring(.76f, 760f), label = "bubble press")
    return graphicsLayer {
        scaleX = 1f + .022f * down.value
        scaleY = 1f - .044f * down.value
        alpha = if (enabled) 1f else .52f
    }.then(if (source == null) Modifier else Modifier.focusRim(source))
        .controlSurface(CircleShape, strong, lightweight)
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
internal fun PillAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, compact: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        TextButton(onClick, modifier.heightIn(min = 48.dp).controlBubble(source, enabled, primary, compact),
            enabled = enabled, shape = CircleShape, interactionSource = source,
            colors = ButtonDefaults.textButtonColors(contentColor = controlInk(MaterialTheme.colors.onSurface),
                disabledContentColor = MaterialTheme.colors.onSurface),
            contentPadding = PaddingValues(horizontal = if (compact) 8.dp else 12.dp, vertical = 6.dp), content = content)
    }
}

@Composable
internal fun SmallAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                         content: @Composable RowScope.() -> Unit) {
    PillAction(onClick, modifier.padding(horizontal = 2.dp), enabled, compact = true, content = content)
}

@Composable
internal fun FoldPill(label: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillAction(onClick, modifier) {
        ScriptText(label, Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        GlyphIcon(if (expanded) Glyph.Up else Glyph.Down, size = 18.dp)
    }
}

@Composable
internal fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.heightIn(min = 48.dp).controlBubble(source, strong = selected, lightweight = true)
        .selectable(selected, interactionSource = source, indication = null, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        ScriptText(label, color = controlInk(MaterialTheme.colors.onSurface), style = MaterialTheme.typography.button,
            fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else null,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
