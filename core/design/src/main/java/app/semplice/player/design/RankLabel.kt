package app.semplice.player.design

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
private fun rankStyle() = MaterialTheme.typography.body2.copy(fontFamily = LocalNumberFont.current)

@Composable
internal fun rankWidth(count: Int): Dp {
    val measure = rememberTextMeasurer()
    val style = rankStyle()
    val density = LocalDensity.current
    val digits = count.coerceAtLeast(1).toString().length
    return remember(measure, style, density, digits) {
        val widest = ('0'..'9').maxOf { measure.measure(it.toString(), style).size.width }
        with(density) { (widest * digits).toDp() + 2.dp }
    }
}

@Composable
internal fun RankLabel(value: Int, width: Dp, tag: String) {
    ScriptText(value.toString(), Modifier.padding(end = 6.dp).width(width).testTag(tag),
        style = rankStyle(), textAlign = TextAlign.End, color = supportingColor(), maxLines = 1)
}
