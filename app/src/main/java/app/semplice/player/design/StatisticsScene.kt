package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import java.time.LocalDate

@Composable
internal fun StatisticsScene(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var group by rememberSaveable { mutableStateOf("artist") }
    val today = LocalDate.now().toEpochDay()
    val since = if (days == 0) Long.MIN_VALUE else today - days + 1
    val rows by remember(since, group) { model.listening.totals(since, group) }.collectAsStateWithLifecycle(emptyList())
    TopLine(stringResource(R.string.statistics), back)
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(listOf(1 to R.string.stats_today, 7 to R.string.stats_week, 30 to R.string.stats_month, 0 to R.string.stats_all)) { (n, label) ->
            ChoicePill(stringResource(label), days == n, { days = n })
        }
    }
    val totals = rows.sumOf { it.elapsed }
    val largest = rows.maxOfOrNull { it.elapsed } ?: 1
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp)) {
        item { ScriptText(stringResource(R.string.stats_time, totals / 60000, rows.sumOf { it.plays }),
            Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.h6) }
        item { LazyRow {
            items(listOf("day" to R.string.stats_daily, "artist" to R.string.stats_artists, "album" to R.string.stats_albums, "track" to R.string.stats_tracks)) { (key, label) ->
                ChoicePill(stringResource(label), group == key, { group = key })
            }
        } }
        if (rows.isEmpty()) item { ScriptText(stringResource(R.string.stats_empty), Modifier.padding(vertical = 20.dp)) }
        items(if (group == "day") rows.sortedByDescending { it.label.toLong() } else rows) { row ->
            val label = if (group == "day") LocalDate.ofEpochDay(row.label.toLong()).toString() else row.label.ifBlank { "—" }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                ScriptText(label, Modifier.weight(1f))
                ScriptText(stringResource(R.string.stats_time, row.elapsed / 60000, row.plays), style = MaterialTheme.typography.caption)
            }
            LinearProgressIndicator(row.elapsed.toFloat() / largest.coerceAtLeast(1), Modifier.fillMaxWidth().padding(vertical = 5.dp))
        }
    }
}

@Composable
internal fun SleepDialog(model: MainViewModel, dismiss: () -> Unit) {
    val deadline by model.sleep.deadline.collectAsStateWithLifecycle()
    var custom by rememberSaveable { mutableStateOf("") }
    val minutes by produceState(0L, deadline) {
        while (deadline > 0) {
            value = ((deadline - android.os.SystemClock.elapsedRealtime() + 59999) / 60000).coerceAtLeast(0)
            kotlinx.coroutines.delay(1000)
        }
    }
    fun select(n: Int) { model.sleep.set(n); dismiss() }
    GlassAlert(dismiss, title = { ScriptText(stringResource(R.string.sleep_timer)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (deadline != 0L) ScriptText(if (deadline < 0) stringResource(R.string.sleep_end) else stringResource(R.string.sleep_minutes, minutes))
            LazyRow { items(listOf(15, 30, 45, 60)) { n -> ChoicePill(stringResource(R.string.sleep_minutes, n), false, { select(n) }) } }
            PillAction({ select(-1) }) { ScriptText(stringResource(R.string.sleep_end)) }
            OutlinedTextField(custom, { custom = it.filter(Char::isDigit).take(4) }, singleLine = true,
                label = { ScriptText(stringResource(R.string.sleep_custom)) })
            if (deadline != 0L) PillAction({ select(0) }) { ScriptText(stringResource(R.string.timer_off)) }
        }
    }, confirmButton = { PillAction({ custom.toIntOrNull()?.let(::select) }, enabled = custom.toIntOrNull() in 1..1440) {
        ScriptText(stringResource(R.string.done)) } }, dismissButton = { TextButton(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}
