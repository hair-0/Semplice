package app.semplice.player.design

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.semplice.player.script.array
import app.semplice.player.script.str
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import kotlinx.serialization.json.*

internal data class ChartPoint(val label: String, val value: Double, val detail: String,
                               val failed: Double, val unknown: Boolean)

internal fun chartPoints(chart: JsonObject): List<ChartPoint> {
    val limit = when (chart.str("kind")) {
        "bar", "line" -> 720
        "ring" -> 8
        "calendar" -> 366
        else -> return emptyList()
    }
    val input = chart.array("points")
    if (input.size > limit) return emptyList()
    var lastDay: LocalDate? = null
    return input.map { entry ->
        val item = entry as? JsonObject ?: return emptyList()
        val number = item.str("value").toDoubleOrNull()?.takeIf { it in 0.0..1e24 } ?: return emptyList()
        val label = item.str("label").take(120)
        if (chart.str("kind") == "calendar") {
            val date = runCatching { LocalDate.parse(label) }.getOrNull() ?: return emptyList()
            if (date.year !in 1..9999 || (lastDay != null && date != lastDay.plusDays(1))) return emptyList()
            lastDay = date
        }
        val failed = item.str("failed").toDoubleOrNull()?.takeIf { it in 0.0..number } ?: 0.0
        ChartPoint(label, number, item.str("detail").take(160).ifBlank { number.toString() },
            failed, item.str("unknown") == "true")
    }
}

@Composable
internal fun PluginMetrics(items: JsonArray) {
    BoxWithConstraints(Modifier.fillMaxWidth().glassCard().padding(14.dp)) {
        val values = items.filterIsInstance<JsonObject>().take(12)
        val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            width < 182.dp -> 1
            width < 270.dp -> 2
            width >= 342.dp && values.size in 7..8 -> 4
            else -> 3
        }
        // The listening overview starts with three totals, followed by four comparisons.
        val groups = if (columns == 4 && values.size == 7) listOf(values.take(3), values.drop(3))
            else values.chunked(columns)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            groups.forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { metric ->
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                            ScriptText(metric.str("label").take(48), style = MaterialTheme.typography.caption,
                                color = supportingColor())
                            ScriptText(metric.str("value").take(80), style = MaterialTheme.typography.subtitle1,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PluginChart(chart: JsonObject, details: ((String) -> Unit)? = null) {
    val t = labels()
    val kind = chart.str("kind")
    if (kind !in listOf("bar", "line", "calendar", "ring")) return
    val points = remember(chart) { chartPoints(chart) }
    val title = chart.str("title").take(96)
    val active = points.any { it.value > 0 }
    var focus by remember(points, kind) { mutableIntStateOf(if (kind == "ring") 0 else points.lastIndex) }
    val selected = points.getOrNull(focus)
    val accent = LocalDecorativeAccent.current
    val ink = MaterialTheme.colors.onSurface
    Column(Modifier.fillMaxWidth().testTag("plugin-chart-$kind").glassCard().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScriptText(title, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.SemiBold)
        if (selected == null || (!active && kind != "calendar")) {
            ScriptText(t("暂无可绘制的数据", "No data in this period"), color = supportingColor())
            return@Column
        }
        val nav = Modifier.semantics {
            contentDescription = title
            stateDescription = selected.label + " · " + selected.detail
            customActions = listOf(
                CustomAccessibilityAction(t("上一个数据点", "Previous point")) {
                    if (focus > 0) { focus--; true } else false
                },
                CustomAccessibilityAction(t("下一个数据点", "Next point")) {
                    if (focus < points.lastIndex) { focus++; true } else false
                })
        }
        when (kind) {
            "ring" -> ShareRing(points, focus, nav) { focus = it }
            "calendar" -> ActivityGrid(points, focus, nav) { focus = it }
            else -> {
                var line by rememberSaveable(kind) { mutableStateOf(kind == "line") }
                BubbleTabs(listOf(t("柱状图", "Bars"), t("折线图", "Line")), if (line) 1 else 0) { line = it == 1 }
                val peak = points.maxBy { it.value }
                val top = peak.value
                ScriptText(t("最高 · ", "Peak · ") + peak.detail, style = MaterialTheme.typography.caption, color = supportingColor())
                val error = MaterialTheme.colors.error
                val hasFailures = points.any { it.failed > 0 }
                if (hasFailures) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        KeyDot(accent, t("成功", "Succeeded"))
                        KeyDot(error, t("失败", "Failed"))
                    }
                }
                fun select(x: Float, width: Int) {
                    focus = (x * points.size / width.coerceAtLeast(1)).toInt().coerceIn(points.indices)
                }
                Canvas(nav.fillMaxWidth().height(145.dp).pointerInput(points) {
                    detectTapGestures { select(it.x, size.width) }
                }.pointerInput(points) {
                    detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) }
                }) {
                    val step = size.width / points.size
                    val height = size.height - 14.dp.toPx()
                    fun center(index: Int) = (index + .5f) * step
                    fun y(value: Double) = size.height - (value / top).toFloat() * height
                    repeat(4) {
                        val h = size.height - height * it / 3f
                        drawLine(ink.copy(alpha = .10f), Offset(0f, h), Offset(size.width, h), 1.dp.toPx())
                    }
                    drawLine(accent.copy(alpha = .22f), Offset(center(focus), 0f),
                        Offset(center(focus), size.height), 1.5.dp.toPx())
                    if (line) {
                        fun series(color: Color, values: (ChartPoint) -> Double) {
                            val path = Path()
                            points.forEachIndexed { index, point ->
                                val x = center(index)
                                val y = y(values(point))
                                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            val area = Path().apply {
                                addPath(path)
                                lineTo(center(points.lastIndex), size.height)
                                lineTo(center(0), size.height)
                                close()
                            }
                            drawPath(area, Brush.verticalGradient(listOf(color.copy(.22f), color.copy(.01f))))
                            drawPath(path, color, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            points.forEachIndexed { index, point ->
                                if (index == focus || points.size <= 14)
                                    drawCircle(color, if (index == focus) 5.dp.toPx() else 2.5.dp.toPx(), Offset(center(index), y(values(point))))
                            }
                        }
                        series(accent) { it.value - it.failed }
                        if (hasFailures) series(error) { it.failed }
                    } else {
                        val width = min(step * .64f, 38.dp.toPx())
                        points.forEachIndexed { index, point ->
                            val x = center(index) - width / 2
                            val h = size.height - y(point.value)
                            val opacity = if (index == focus) 1f else .70f
                            val rounding = CornerRadius(min(width * .32f, 6.dp.toPx()))
                            if (h > 0) drawRoundRect(Brush.verticalGradient(listOf(accent.copy(opacity),
                                accent.copy(opacity * .58f))), Offset(x, size.height - h), Size(width, h), rounding)
                            if (point.failed > 0) drawRoundRect(error.copy(opacity), Offset(x, size.height - h),
                                Size(width, size.height - y(point.failed)), rounding)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(0, points.size / 2, points.lastIndex).distinct().forEach {
                        ScriptText(points[it].label.takeLast(10), color = supportingColor(), style = MaterialTheme.typography.caption)
                    }
                }
            }
        }
        ScriptText(selected.label + "   ·   " + selected.detail, style = MaterialTheme.typography.body2,
            fontWeight = FontWeight.Medium)
        if (details != null) SmallAction({ details(selected.label) }) {
            ScriptText(t("查看所选日期", "Open selected period"))
        }
    }
}

@Composable
private fun KeyDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Spacer(Modifier.size(9.dp).background(color, CircleShape))
        ScriptText(text, style = MaterialTheme.typography.caption)
    }
}

@Composable
private fun ShareRing(points: List<ChartPoint>, focus: Int, modifier: Modifier, pick: (Int) -> Unit) {
    val sum = points.sumOf { it.value }
    val colors = listOf(LocalDecorativeAccent.current, Color(0xff22ad94), Color(0xffea9846), Color(0xffb874d8),
        Color(0xffe86582), Color(0xff7a8ca4), Color(0xff528dcb), Color(0xff968d58))
    fun percent(index: Int) = String.format(Locale.ROOT, "%.1f%%", points[index].value * 100 / sum)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(modifier.size(154.dp).pointerInput(points) {
            detectTapGestures { pos ->
                val delta = pos - Offset(size.width / 2f, size.height / 2f)
                if (delta.getDistance() < size.width * .23f || delta.getDistance() > size.width * .5f) return@detectTapGestures
                var angle = (atan2(delta.y, delta.x) * 180f / PI.toFloat() + 450f) % 360f
                for ((i, point) in points.withIndex()) {
                    angle -= (point.value / sum * 360).toFloat()
                    if (angle < 0f) { pick(i); break }
                }
            }
        }) {
            var start = -90f
            val inset = 17.dp.toPx()
            points.forEachIndexed { index, point ->
                val sweep = (point.value / sum * 360).toFloat()
                val gap = if (sweep >= 359.9f) 0f else min(2.5f, sweep * .18f)
                drawArc(colors[index], start + gap / 2, sweep - gap, false, Offset(inset, inset),
                    Size(size.width - 2 * inset, size.height - 2 * inset),
                    style = Stroke((if (index == focus) 27.dp else 19.dp).toPx()))
                start += sweep
            }
        }
        ScriptText(percent(focus), style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.SemiBold)
    }
    Column {
        points.forEachIndexed { i, point ->
            Row(Modifier.fillMaxWidth().clickable { pick(i) }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Spacer(Modifier.size(10.dp).background(colors[i], CircleShape))
                ScriptText(point.label, Modifier.weight(1f), style = MaterialTheme.typography.body2,
                    fontWeight = if (focus == i) FontWeight.SemiBold else FontWeight.Normal)
                ScriptText(percent(i), style = MaterialTheme.typography.body2)
            }
        }
    }
}

@Composable
private fun ActivityGrid(points: List<ChartPoint>, focus: Int, modifier: Modifier, pick: (Int) -> Unit) {
    val t = labels()
    val accent = LocalDecorativeAccent.current
    val empty = MaterialTheme.colors.onSurface.copy(.08f)
    val outline = MaterialTheme.colors.onSurface
    val first = LocalDate.parse(points.first().label)
    val offset = first.dayOfWeek.value - 1
    val weeks = (points.size + offset + 6) / 7
    val max = points.maxOf { it.value }.coerceAtLeast(.000001)
    // Snap the canvas to the same pixel grid as the month labels, even at fractional densities.
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val cellPx = with(density) { maxOf(15.dp.roundToPx(), 14.sp.roundToPx()) }.coerceAtLeast(1)
    val monthHeight = with(density) { maxOf(23.dp, 18.sp.toDp()) }
    val step = with(density) { cellPx.toDp() }
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue, focus, cellPx) {
        if (scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
        val x = (focus + offset) / 7 * cellPx
        val viewport = weeks * cellPx - scroll.maxValue
        if (x < scroll.value) scroll.scrollTo(x)
        else if (x + cellPx > scroll.value + viewport) scroll.scrollTo(x + cellPx - viewport)
    }
    val pattern = remember(t.zh) { DateTimeFormatter.ofPattern(if (t.zh) "M月" else "MMM", Locale.ENGLISH) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.padding(top = monthHeight).height(step * 7), verticalArrangement = Arrangement.SpaceBetween) {
            listOf(t("一","Mon"),t("四","Thu"),t("日","Sun")).forEach {
                ScriptText(it, color = supportingColor(), style = MaterialTheme.typography.caption)
            }
        }
        // An odd remainder at the end of the scroll range used to show slivers
        // of a week behind the weekday labels. Keep the viewport a whole number of weeks.
        Column(Modifier.testTag("chart-weeks").layout { measurable, constraints ->
            val limit = if (constraints.hasBoundedWidth && constraints.maxWidth >= cellPx)
                (constraints.maxWidth / cellPx * cellPx).coerceAtLeast(constraints.minWidth)
            else constraints.maxWidth
            val child = measurable.measure(constraints.copy(maxWidth = limit))
            layout(child.width, child.height) { child.placeRelative(0, 0) }
        }.horizontalScroll(scroll)) {
            Row {
                var lastMonth = -1
                repeat(weeks) { week ->
                    val date = first.plusDays((week * 7 - offset).toLong())
                    val month = date.monthValue
                    Box(Modifier.width(step).height(monthHeight)) {
                        if (month != lastMonth && week < weeks - 1 &&
                            (week != 0 || date.plusWeeks(2).monthValue == month)) {
                            ScriptText(date.format(pattern), Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                                .graphicsLayer { alpha = if (week * cellPx < scroll.value) 0f else 1f },
                                color = supportingColor(), style = MaterialTheme.typography.caption, maxLines = 1)
                        }
                    }
                    lastMonth = month
                }
            }
            Canvas(modifier.width(step * weeks).height(step * 7).pointerInput(points, rtl, cellPx) {
                detectTapGestures { pos ->
                    val column = (pos.x / cellPx).toInt()
                    val row = (pos.y / cellPx).toInt()
                    if (column !in 0 until weeks || row !in 0..6 || pos.x < 0 || pos.y < 0) return@detectTapGestures
                    val week = if (rtl) weeks - 1 - column else column
                    val index = week * 7 + row - offset
                    if (index in points.indices) pick(index)
                }
            }) {
                val cell = step.toPx()
                points.forEachIndexed { i, point ->
                    val week = (i + offset) / 7
                    // Row and horizontalScroll already adapt to RTL. Canvas coordinates do not.
                    val column = if (rtl) weeks - 1 - week else week
                    val center = Offset((column + .5f) * cell, ((i + offset) % 7 + .5f) * cell)
                    val level = ceil(sqrt(point.value / max) * 4).toFloat()
                    drawCircle(if (level == 0f) empty else accent.copy(alpha = .16f + .21f * level), cell * .37f, center)
                    if (point.unknown) drawCircle(outline.copy(.6f), cell * .14f, center)
                    if (i == focus) drawCircle(outline, cell * .44f, center, style = Stroke(1.3.dp.toPx()))
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        ScriptText(t("少", "Less"), color = supportingColor(), style = MaterialTheme.typography.caption)
        repeat(5) { level -> Spacer(Modifier.size(10.dp).background(
            if (level == 0) empty else accent.copy(alpha = .16f + .21f * level), CircleShape)) }
        ScriptText(t("多", "More"), color = supportingColor(), style = MaterialTheme.typography.caption)
    }
}
