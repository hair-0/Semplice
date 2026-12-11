package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.semplice.player.data.SurfaceMaterial

@Composable
internal fun PillAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit) {
    TextButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(backgroundColor = LocalDecorativeAccent.current.copy(alpha = .12f)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), content = content)
}

@Composable
internal fun FoldPill(label: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier.glassMaterial(CircleShape, SurfaceMaterial.LIQUID, .60f, LocalWallpaperLayers.current)
        .heightIn(min = 48.dp), shape = CircleShape, contentPadding = PaddingValues(horizontal = 16.dp)) {
        ScriptText(label, Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        GlyphIcon(if (expanded) Glyph.Up else Glyph.Down, size = 18.dp)
    }
}
