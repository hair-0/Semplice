package app.semplice.player.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.IconButton
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class Glyph {
    Library, Search, Source, Settings, Back, Down, Forward, Import, Reload, Play, Pause, Previous, Next,
    Shuffle, Repeat, RepeatOne, Queue, Music, Heart, HeartOn, More, Sort, Close, Plus, Download, Check,
    Up, Trash, ArrowDown, Brightness, Moon, Language, Info, Clock, Edit, Reorder, Share, Star, StarOn, Comment, Equalizer, MultiSelect, Puzzle, Palette, Lightbulb,
}

@Composable
internal fun GlyphIcon(glyph: Glyph, description: String? = null, tint: Color = LocalContentColor.current, size: Dp = 24.dp) {
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(Modifier.size(size).then(semantics)) {
        val ratio = this.size.minDimension / 24
        scale(ratio, ratio, Offset.Zero) { paintGlyph(glyph, tint) }
    }
}

@Composable
internal fun GlyphButton(
    glyph: Glyph,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
) {
    IconButton(onClick, modifier = modifier, enabled = enabled) {
        GlyphIcon(glyph, description, if (enabled) tint else tint.copy(alpha = .37f))
    }
}

private fun DrawScope.paintGlyph(glyph: Glyph, tint: Color) {
    val outline = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(x: Int, y: Int, toX: Int, toY: Int) =
        drawLine(tint, Offset(x.toFloat(), y.toFloat()), Offset(toX.toFloat(), toY.toFloat()), 1.75f, StrokeCap.Round)
    fun path(fill: Boolean = false, steps: Path.() -> Unit) {
        val p = Path().apply(steps)
        if (fill) drawPath(p, tint) else drawPath(p, tint, style = outline)
    }
    fun dot(x: Float, y: Float, radius: Float = 1.2f) = drawCircle(tint, radius, Offset(x, y))
    when (glyph) {
        Glyph.Library -> {
            line(4, 5, 4, 19); line(9, 5, 9, 19); line(14, 5, 14, 19); line(17, 5, 21, 18)
        }
        Glyph.Search -> {
            drawCircle(tint, 6.2f, Offset(10f, 10f), style = outline); line(15, 15, 21, 21)
        }
        Glyph.Source -> {
            path { moveTo(3f, 8f); quadraticTo(12f, .8f, 21f, 8f) }
            path { moveTo(6f, 12f); quadraticTo(12f, 7f, 18f, 12f) }
            path { moveTo(9f, 16f); quadraticTo(12f, 13f, 15f, 16f) }
            dot(12f, 20f)
        }
        Glyph.Brightness -> {
            drawCircle(tint, 4.2f, Offset(12f, 12f), style = outline)
            line(12, 2, 12, 5); line(12, 19, 12, 22); line(2, 12, 5, 12); line(19, 12, 22, 12)
            line(5, 5, 7, 7); line(17, 17, 19, 19); line(5, 19, 7, 17); line(17, 7, 19, 5)
        }
        Glyph.Moon -> path {
            moveTo(15f, 3f); cubicTo(7f, 2f, 2f, 10f, 6f, 17f)
            cubicTo(10f, 24f, 20f, 21f, 21f, 13f)
            cubicTo(14f, 16f, 9f, 9f, 15f, 3f); close()
        }
        Glyph.Language -> {
            drawCircle(tint, 9f, Offset(12f, 12f), style = outline)
            line(3, 12, 21, 12)
            path {
                moveTo(12f, 3f); cubicTo(6f, 7.5f, 6f, 16.5f, 12f, 21f)
                cubicTo(18f, 16.5f, 18f, 7.5f, 12f, 3f)
            }
        }
        Glyph.Puzzle -> path {
            moveTo(3f, 8f); lineTo(8f, 8f); lineTo(8f, 6f)
            cubicTo(8f, 2.5f, 14f, 2.5f, 14f, 6f)
            lineTo(14f, 8f); lineTo(20f, 8f); lineTo(20f, 12f)
            cubicTo(16f, 11f, 16f, 17f, 20f, 16f)
            lineTo(20f, 21f); lineTo(3f, 21f); close()
        }
        Glyph.Palette -> {
            path { moveTo(21f, 12f); cubicTo(21f, 4f, 13f, 1f, 7f, 5f)
                cubicTo(1f, 9f, 2f, 17f, 8f, 20f); cubicTo(13f, 23f, 17f, 20f, 15f, 16f)
                cubicTo(14f, 14f, 15f, 13f, 17f, 13f); cubicTo(19f, 13f, 21f, 14f, 21f, 12f); close() }
            dot(7f, 11f); dot(10f, 7.5f); dot(15f, 7.5f); dot(7f, 15f)
        }
        Glyph.Lightbulb -> {
            path { moveTo(10f, 17f); lineTo(10f, 15.5f); cubicTo(3f, 12f, 6f, 4f, 12f, 4f)
                cubicTo(18f, 4f, 21f, 12f, 14f, 15.5f); lineTo(14f, 17f); close() }
            line(10, 20, 14, 20); line(11, 22, 13, 22)
        }
        Glyph.Comment -> {
            path { moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 16f); lineTo(10f, 16f);
                lineTo(5f, 20f); lineTo(5f, 16f); lineTo(4f, 16f); close() }
            line(8, 9, 16, 9); line(8, 12, 13, 12)
        }
        Glyph.Equalizer -> {
            line(5, 4, 5, 20); line(12, 4, 12, 20); line(19, 4, 19, 20)
            line(2, 10, 8, 10); line(9, 15, 15, 15); line(16, 7, 22, 7)
        }
        Glyph.MultiSelect -> {
            path { moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close() }
            line(8, 12, 11, 15); line(11, 15, 16, 9)
        }
        Glyph.Info -> {
            drawCircle(tint, 9f, Offset(12f, 12f), style = outline)
            dot(12f, 8f)
            line(12, 11, 12, 16)
        }
        Glyph.Clock -> {
            drawCircle(tint, 8.4f, Offset(12f, 12f), style = outline)
            line(12, 7, 12, 12); line(12, 12, 16, 14)
        }
        Glyph.Edit -> {
            path { moveTo(4f, 16f); lineTo(15.5f, 4.5f); lineTo(19.5f, 8.5f); lineTo(8f, 20f); lineTo(4f, 20f); close() }
            line(13, 7, 17, 11)
        }
        Glyph.Reorder -> {
            for (y in listOf(6f, 12f, 18f)) { dot(9f, y, 1.5f); dot(15f, y, 1.5f) }
        }
        Glyph.Share -> {
            line(7, 11, 16, 6); line(7, 13, 16, 18)
            drawCircle(tint, 2.6f, Offset(5f, 12f), style = outline)
            drawCircle(tint, 2.6f, Offset(18f, 5f), style = outline)
            drawCircle(tint, 2.6f, Offset(18f, 19f), style = outline)
        }
        Glyph.Star, Glyph.StarOn -> path(glyph == Glyph.StarOn) {
            moveTo(12f, 3f); lineTo(14.8f, 8.7f); lineTo(21.2f, 9.6f); lineTo(16.6f, 14.1f)
            lineTo(17.7f, 20.4f); lineTo(12f, 17.4f); lineTo(6.3f, 20.4f)
            lineTo(7.4f, 14.1f); lineTo(2.8f, 9.6f); lineTo(9.2f, 8.7f); close()
        }
        Glyph.Settings -> {
            path {
                moveTo(10f, 3f); lineTo(14f, 3f); lineTo(15f, 6f); lineTo(18f, 6f)
                lineTo(20f, 9f); lineTo(18.5f, 12f); lineTo(20f, 15f); lineTo(18f, 18f)
                lineTo(15f, 18f); lineTo(14f, 21f); lineTo(10f, 21f); lineTo(9f, 18f)
                lineTo(6f, 18f); lineTo(4f, 15f); lineTo(5.5f, 12f); lineTo(4f, 9f)
                lineTo(6f, 6f); lineTo(9f, 6f); close()
            }
            drawCircle(tint, 2.7f, Offset(12f, 12f), style = outline)
        }
        Glyph.Back -> { line(20, 12, 4, 12); line(4, 12, 10, 6); line(4, 12, 10, 18) }
        Glyph.Down -> { line(5, 9, 12, 16); line(12, 16, 19, 9) }
        Glyph.Forward -> { line(9, 5, 16, 12); line(16, 12, 9, 19) }
        Glyph.Import -> {
            path { moveTo(3f, 19f); lineTo(3f, 7f); lineTo(10f, 7f); lineTo(12f, 9f); lineTo(21f, 9f); lineTo(21f, 19f); close() }
            line(12, 11, 12, 17); line(9, 14, 15, 14)
        }
        Glyph.Reload -> {
            drawArc(tint, -27f, 295f, false, Offset(4f, 4f), Size(16f, 16f), style = outline)
            path { moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f) }
        }
        Glyph.Play -> path(true) { moveTo(8f, 4.5f); lineTo(20f, 12f); lineTo(8f, 19.5f); close() }
        Glyph.Pause -> {
            drawRoundRect(tint, Offset(6.5f, 5f), Size(4f, 14f), CornerRadius(1f))
            drawRoundRect(tint, Offset(13.5f, 5f), Size(4f, 14f), CornerRadius(1f))
        }
        Glyph.Previous -> {
            path(true) { moveTo(18f, 5f); lineTo(8f, 12f); lineTo(18f, 19f); close() }; line(5, 6, 5, 18)
        }
        Glyph.Next -> {
            path(true) { moveTo(6f, 5f); lineTo(16f, 12f); lineTo(6f, 19f); close() }; line(19, 6, 19, 18)
        }
        Glyph.Shuffle -> {
            path { moveTo(3f, 6f); lineTo(7f, 6f); lineTo(17f, 18f); lineTo(21f, 18f); moveTo(18f, 15f); lineTo(21f, 18f); lineTo(18f, 21f) }
            path { moveTo(3f, 18f); lineTo(7f, 18f); lineTo(17f, 6f); lineTo(21f, 6f); moveTo(18f, 3f); lineTo(21f, 6f); lineTo(18f, 9f) }
        }
        Glyph.Repeat, Glyph.RepeatOne -> {
            path {
                moveTo(4f, 11f); lineTo(4f, 6f); lineTo(20f, 6f)
                moveTo(17f, 3f); lineTo(20f, 6f); lineTo(17f, 9f)
                moveTo(20f, 13f); lineTo(20f, 18f); lineTo(4f, 18f)
                moveTo(7f, 15f); lineTo(4f, 18f); lineTo(7f, 21f)
            }
            if (glyph == Glyph.RepeatOne) path { moveTo(10.5f, 11f); lineTo(12.5f, 9.5f); lineTo(12.5f, 14.5f) }
        }
        Glyph.Queue -> {
            line(3, 6, 21, 6); line(3, 12, 16, 12); line(3, 18, 12, 18)
            path(true) { moveTo(17f, 15f); lineTo(22f, 18f); lineTo(17f, 21f); close() }
        }
        Glyph.Music -> {
            line(10, 16, 10, 6); line(10, 6, 19, 4); line(19, 4, 19, 14)
            dot(7.8f, 16.9f, 2.8f); dot(16.6f, 14.9f, 2.8f)
        }
        Glyph.Heart, Glyph.HeartOn -> path(glyph == Glyph.HeartOn) {
            moveTo(12f, 20f); cubicTo(8f, 17f, 3f, 13.5f, 3f, 9f)
            cubicTo(3f, 4f, 9f, 3f, 12f, 7f); cubicTo(15f, 3f, 21f, 4f, 21f, 9f)
            cubicTo(21f, 13.5f, 16f, 17f, 12f, 20f); close()
        }
        Glyph.More -> { dot(12f, 5f); dot(12f, 12f); dot(12f, 19f) }
        Glyph.Sort -> { line(4, 6, 20, 6); line(4, 12, 15, 12); line(4, 18, 10, 18) }
        Glyph.Close -> { line(6, 6, 18, 18); line(18, 6, 6, 18) }
        Glyph.Plus -> { line(5, 12, 19, 12); line(12, 5, 12, 19) }
        Glyph.Download -> { line(12, 3, 12, 15); line(7, 10, 12, 15); line(12, 15, 17, 10); line(5, 20, 19, 20) }
        Glyph.Check -> { line(5, 12, 10, 17); line(10, 17, 19, 7) }
        Glyph.Up -> { line(12, 20, 12, 4); line(6, 10, 12, 4); line(12, 4, 18, 10) }
        Glyph.ArrowDown -> { line(12, 4, 12, 20); line(6, 14, 12, 20); line(12, 20, 18, 14) }
        Glyph.Trash -> {
            line(4, 6, 20, 6); line(9, 4, 15, 4); line(10, 10, 10, 17); line(14, 10, 14, 17)
            path { moveTo(6f, 6f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 6f) }
        }
    }
}
