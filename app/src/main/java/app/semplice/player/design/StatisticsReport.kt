package app.semplice.player.design

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.script.array
import app.semplice.player.script.str
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Validate the signed script response before a date picker is composed. */
internal fun JsonObject.validReportRange(): Boolean = runCatching {
    val start = LocalDate.parse(str("from"))
    val end = LocalDate.parse(str("to"))
    val today = LocalDate.parse(str("today"))
    this["params"] is JsonObject && start.toEpochDay() >= 0 && start <= end && end <= today && today.year <= 9999
}.getOrDefault(false)

internal fun reportDetails(page: JsonObject, label: String): JsonObject? = runCatching {
    val report = page.getValue("report").jsonObject
    val today = LocalDate.parse(report.str("today"))
    val month = if (label.length == 7) YearMonth.parse(label) else null
    // Timeline months may be partial. Date cells also come from the independent annual calendar.
    val first = if (month == null) LocalDate.parse(label)
        else maxOf(month.atDay(1), LocalDate.parse(report.str("from")))
    val end = if (month == null) minOf(first, today)
        else minOf(month.atEndOfMonth(), today, LocalDate.parse(report.str("to")))
    require(first <= end && first.toEpochDay() >= 0)
    reportDates(report.getValue("details").jsonObject, first, end)
}.getOrNull()

private fun reportDates(params: JsonObject, first: LocalDate, end: LocalDate) = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    put("period", "custom")
    put("from", first.toString())
    put("to", end.toString())
    put("drill", true)
}

@Composable
internal fun ReportPeriodDialog(report: JsonObject, dismiss: () -> Unit, apply: (JsonObject) -> Unit) {
    val t = labels()
    val context = LocalContext.current
    val last = remember(report) { LocalDate.parse(report.str("today")) }
    var to by remember(report) { mutableStateOf(LocalDate.parse(report.str("to"))) }
    var from by remember(report) { mutableStateOf(maxOf(LocalDate.parse(report.str("from")), to.minusDays(365))) }
    var target by remember { mutableIntStateOf(0) }
    if (target != 0) DisposableEffect(target) {
        val first = target == 1
        val date = if (first) from else to
        val picker = DatePickerDialog(context, { _, year, month, day ->
            val value = LocalDate.of(year, month + 1, day)
            if (first) from = value else to = value
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        picker.datePicker.minDate = LocalDate.ofEpochDay(0).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        picker.datePicker.maxDate = last.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        picker.setOnDismissListener { target = 0 }
        picker.show()
        onDispose { picker.dismiss() }
    }
    val valid = ChronoUnit.DAYS.between(from, to) in 0..365
    GlassAlert(dismiss, title = { ScriptText(t("自选日期", "Date range")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()).testTag("report-period"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PillAction({ target = 1 }) { ScriptText(t("起始  ", "From  ") + from) }
            PillAction({ target = 2 }) { ScriptText(t("结束  ", "To  ") + to) }
            if (!valid) ScriptText(t("结束日不能早于起始日，最多选择 366 天。", "Choose 1 to 366 days in chronological order."),
                color = MaterialTheme.colors.error)
        }
    }, confirmButton = {
        PillAction({ apply(reportDates(report.getValue("params").jsonObject, from, to)) }, enabled = valid) {
            ScriptText(t("查看报告", "View report"))
        }
    }, dismissButton = { SmallAction(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}

/** Only aggregate metrics and the timeline are shared. No titles, model names, costs per request or paths. */
internal fun statisticsCard(context: Context, page: JsonObject): Bitmap {
    val report = page.getValue("report").jsonObject
    val chart = page.array("charts").first().jsonObject
    val points = chartPoints(chart)
    val metrics = page.array("metrics").filterIsInstance<JsonObject>().take(8)
    val extra = if (metrics.size > 6) 152 else 0
    val image = createBitmap(1080, 1320 + extra)
    val canvas = Canvas(image)
    val bg = Paint().apply {
        shader = LinearGradient(0f, 0f, 1080f, 1320f, 0xff112942.toInt(), 0xff153935.toInt(), Shader.TileMode.CLAMP)
    }
    canvas.drawPaint(bg)
    val ink = 0xfff3fffa.toInt()
    val muted = 0xffb2d6d3.toInt()
    val accent = 0xff8ef4cc.toInt()
    val whiteGlass = 0x13ffffff
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    fun text(value: String, x: Float, y: Float, size: Float, color: Int, width: Float, face: Typeface = Typeface.DEFAULT) {
        paint.apply { textSize = size; this.color = color; typeface = face }
        canvas.drawText(TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END).toString(), x, y, paint)
    }
    text("Semplice", 72f, 105f, 58f, accent, 500f, context.resources.getFont(R.font.dancing_script))
    text(page.str("title"), 72f, 220f, 72f, ink, 930f, Typeface.DEFAULT_BOLD)
    text(report.str("from") + "   —   " + report.str("to"), 72f, 287f, 34f, muted, 934f)
    metrics.forEachIndexed { index, value ->
        val x = 72f + 480f * (index % 2)
        val y = 347f + 152f * (index / 2)
        paint.color = whiteGlass
        canvas.drawRoundRect(x, y, x + 456f, y + 132f, 32f, 32f, paint)
        text(value.str("label"), x + 26f, y + 43f, 26f, muted, 400f)
        text(value.str("value"), x + 26f, y + 98f, 42f, ink, 400f, Typeface.DEFAULT_BOLD)
    }
    canvas.translate(0f, extra.toFloat())
    text(chart.str("title"), 72f, 882f, 36f, ink, 922f, Typeface.DEFAULT_BOLD)
    val groups = points.chunked((points.size + 47).coerceAtLeast(48) / 48)
    val series = groups.map { bucket -> bucket.sumOf { it.value } / bucket.size }
    val max = series.maxOrNull()?.coerceAtLeast(0.0000001) ?: 1.0
    val step = 936f / series.size.coerceAtLeast(1)
    val width = minOf(60f, step * .74f)
    series.forEachIndexed { n, value ->
        val center = 72f + step * (n + .5f)
        val height = (value / max * 242).toFloat().coerceAtLeast(3f)
        paint.color = if (value > 0) accent else muted
        canvas.drawRoundRect(center - width / 2, 1196f - height, center + width / 2, 1196f, 9f, 9f, paint)
    }
    text(points.firstOrNull()?.label.orEmpty(), 72f, 1256f, 26f, muted, 430f)
    if (points.size > 1) text(points.last().label, 818f, 1256f, 26f, muted, 190f)
    return image
}

@Composable
internal fun ShareStatistics(page: JsonObject, dismiss: () -> Unit) {
    val t = labels()
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val preview by produceState<Bitmap?>(null, page) {
        try { value = withContext(Dispatchers.Default) { statisticsCard(context, page) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    GlassAlert(dismiss, title = { ScriptText(t("分享预览", "Share preview")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            preview?.let { Image(it.asImageBitmap(), t("统计卡片", "Statistics card"),
                Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height).testTag("report-preview")) }
            if (failed) ScriptText(stringResource(R.string.action_failed), color = MaterialTheme.colors.error)
        }
    }, confirmButton = {
        PillAction({
            val bitmap = preview ?: return@PillAction
            sharing = true
            scope.launch {
                try { shareCard(context, bitmap); dismiss() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { sharing = false }
            }
        }, enabled = !sharing && preview != null) { ScriptText(stringResource(R.string.player_share)) }
    }, dismissButton = { SmallAction(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}
