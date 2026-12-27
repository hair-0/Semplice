package app.semplice.player.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** A control samples the wallpaper only. Repeated row icons use the same rim without a blur layer. */
@Composable
internal fun Modifier.controlBubble(source: MutableInteractionSource? = null, enabled: Boolean = true,
                                    strong: Boolean = false, lightweight: Boolean = false): Modifier {
    val colors = MaterialTheme.colors
    val accent = LocalDecorativeAccent.current
    val style = LocalStyleSettings.current
    val glass = LocalGlassEnabled.current
    val policy = LocalRenderPolicy.current
    val pressed = source?.collectIsPressedAsState()?.value == true
    val target = if (pressed && enabled) 1f else 0f
    val down = if (style.visual.pageMotion && policy.animations)
        animateFloatAsState(target, spring(.78f, 850f), label = "bubble press").value else 0f
    val rim = if (colors.isLight) Color.White.copy(.85f) else Color.White.copy(.36f)
    val tint = (if (strong) .24f else .095f) + down * .12f
    val base = if (glass && !lightweight && !policy.efficient)
        Modifier.glassMaterial(CircleShape, style.material, .62f, LocalWallpaperLayers.current)
    else Modifier.background(colors.surface.copy(if (!glass) 1f else if (policy.efficient) .85f else .56f), CircleShape)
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
    TextButton(onClick, modifier.padding(horizontal = 2.dp).heightIn(min = 48.dp).controlBubble(source, enabled, lightweight = true),
        enabled = enabled, shape = CircleShape, interactionSource = source,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colors.onSurface),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), content = content)
}

@Composable
internal fun FoldPill(label: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillAction(onClick, modifier) {
        ScriptText(label, Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        GlyphIcon(if (expanded) Glyph.Up else Glyph.Down, size = 18.dp)
    }
}
