package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.ListeningBar
import app.semplice.player.data.ListeningTotal
import app.semplice.player.data.listeningBars
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
internal fun StatisticsScene(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var group by rememberSaveable { mutableStateOf("artist") }
    var count by rememberSaveable { mutableStateOf(false) }
    val today by produceState(LocalDate.now()) {
        while (true) {
            kotlinx.coroutines.delay(60_000)
            value = LocalDate.now()
        }
    }
    val end = today.toEpochDay()
    val since = if (days == 0) Long.MIN_VALUE else end - days + 1
    var selected by rememberSaveable(days, end) { mutableStateOf<Long?>(null) }
    val daily by remember(since, end) { model.listening.totals(since, "day", end) }
        .collectAsStateWithLifecycle(emptyList())
    val bars = remember(daily, end, days) { listeningBars(daily, today, days) }
    val focus = bars.firstOrNull { it.from == selected }
    val start = focus?.from ?: since
    val through = focus?.through ?: end
    val records by key(start, through, group) {
        remember { model.listening.totals(start, group, through) }.collectAsStateWithLifecycle(emptyList())
    }
    val rows = remember(records, group, count) {
        when {
            group == "day" -> records.sortedByDescending { it.label.toLongOrNull() }
            count -> records.sortedByDescending { it.plays }
            else -> records
        }
    }
    fun metric(row: ListeningTotal) = if (count) row.plays.toLong() else row.elapsed
    val largest = rows.maxOfOrNull(::metric)?.coerceAtLeast(1L) ?: 1L
    val showArtwork = LocalStyleSettings.current.visual.statisticsArtwork
    // Share a single Room subscription across visible streaming rows.
    val onlineArtwork = if (showArtwork && (group == "track" || group == "album") &&
        remember(rows) { rows.any { row -> row.sampleTrackId?.startsWith("plugin:") == true } }) {
        val favorites by model.library.onlineFavorites.collectAsStateWithLifecycle(emptyList())
        remember(favorites) { favorites.associate { "plugin:" + it.key to it.artwork } }
    } else emptyMap()
    TopLine(stringResource(R.string.statistics), back)
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(listOf(1 to R.string.stats_today, 7 to R.string.stats_week, 30 to R.string.stats_month, 0 to R.string.stats_all)) { (n, label) ->
            ChoicePill(stringResource(label), days == n, { days = n }, Modifier.testTag("stats-days-$n"))
        }
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom + 12.dp)) {
        item {
            val total = bars.sumOf { it.elapsed }
            val plays = bars.sumOf { it.plays }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(LocalDecorativeAccent.current.copy(alpha = .065f)).padding(12.dp)) {
                ScriptText(statsSummary(total, plays), style = MaterialTheme.typography.h6)
                LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { ChoicePill(stringResource(R.string.stats_duration), !count, { count = false }, Modifier.testTag("stats-duration")) }
                    item { ChoicePill(stringResource(R.string.stats_count), count, { count = true }, Modifier.testTag("stats-count")) }
                }
                if (bars.isNotEmpty()) {
                    key(days) {
                        ListeningChart(bars, days == 0, count, focus?.from) { selected = if (selected == it) null else it }
                    }
                    if (focus != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).testTag("stats-detail")) {
                                ScriptText(focus.dateLabel(days == 0), style = MaterialTheme.typography.subtitle1)
                                ScriptText(statsSummary(focus.elapsed, focus.plays), style = MaterialTheme.typography.body2)
                            }
                            GlyphButton(Glyph.Close, stringResource(R.string.stats_clear_date), { selected = null })
                        }
                    } else ScriptText(stringResource(R.string.stats_chart_hint), style = MaterialTheme.typography.caption,
                        color = supportingColor(), modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        item {
            LazyRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("day" to R.string.stats_daily, "artist" to R.string.stats_artists, "album" to R.string.stats_albums,
                    "track" to R.string.stats_tracks)) { (key, label) ->
                    ChoicePill(stringResource(label), group == key, { group = key }, Modifier.testTag("stats-group-$key"))
                }
            }
        }
        if (rows.isEmpty()) item {
            ScriptText(stringResource(if (focus == null) R.string.stats_empty else R.string.stats_none_here),
                Modifier.padding(vertical = 20.dp))
        }
        item {
            SwitchRow(stringResource(R.string.statistics_artwork), null, showArtwork, true, "statistics-artwork") { enabled ->
                model.editVisual { it.copy(statisticsArtwork = enabled) }
            }
        }
        items(rows, key = { it.groupKey }) { row ->
            val label = if (group == "day") LocalDate.ofEpochDay(row.label.toLong()).toString() else row.label.ifBlank { "—" }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showArtwork && group != "day") {
                    when (group) {
                        "artist" -> ArtistPortrait(model, row.groupKey, label, row.sampleTrackId, Modifier.size(40.dp)
                            .clip(RoundedCornerShape(10.dp)), 120)
                        else -> RankingArtwork(model, row.sampleTrackId, row.sampleTrackId?.let(onlineArtwork::get))
                    }
                    Spacer(Modifier.width(10.dp))
                }
                ScriptText(label, Modifier.weight(1f).padding(end = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                ScriptText(statsSummary(row.elapsed, row.plays.toLong()), style = MaterialTheme.typography.caption)
            }
            val track = LocalDecorativeAccent.current
            Box(Modifier.fillMaxWidth().padding(vertical = 7.dp).height(5.dp).clip(RoundedCornerShape(4.dp))
                .background(track.copy(alpha = .12f))) {
                Box(Modifier.fillMaxWidth((metric(row).toFloat() / largest).coerceIn(0f, 1f)).fillMaxHeight().background(track))
            }
        }
    }
}

@Composable
private fun RankingArtwork(model: MainViewModel, id: String?, url: String?) {
    val online = id?.let { app.semplice.player.plugins.onlineMediaId(it) }
    if (online != null) {
        val settings = LocalStyleSettings.current
        val enabled = if (online.providerId == "youtube") settings.youtubeEnabled else settings.bilibiliEnabled
        SearchArtwork(model, url.takeIf { enabled }, Modifier.size(40.dp))
    } else {
        val track by remember(id) { id?.let(model.library::observeTrack) ?: kotlinx.coroutines.flow.flowOf(null) }
            .collectAsStateWithLifecycle(null)
        Artwork(track?.takeIf { it.available }, model.covers, 40.dp)
    }
}

@Composable private fun statsSummary(time: Long, plays: Long): String =
    if (time in 1..59_999) stringResource(R.string.stats_seconds, (time / 1000).coerceAtLeast(1), plays)
    else stringResource(R.string.stats_time, time / 60_000, plays)

private fun ListeningBar.dateLabel(monthly: Boolean): String {
    val date = LocalDate.ofEpochDay(from)
    return if (monthly) YearMonth.from(date).toString() else date.toString()
}

@Composable
private fun ListeningChart(bars: List<ListeningBar>, monthly: Boolean, count: Boolean, focus: Long?, pick: (Long) -> Unit) {
    val accent = LocalDecorativeAccent.current
    val maximum = bars.maxOf { it.value(count) }.coerceAtLeast(1L)
    val chart = rememberLazyListState()
    LaunchedEffect(bars.size) { chart.scrollToItem(bars.lastIndex) }
    val mask = remember(monthly) { DateTimeFormatter.ofPattern(if (monthly) "yy/MM" else "M/d") }
    val shape = RoundedCornerShape(8.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("stats-bars")) {
        val cell = (maxWidth / bars.size).coerceAtLeast(48.dp)
        LazyRow(state = chart) {
            items(bars, key = { it.from }) { bar ->
                val active = bar.from == focus
                val date = LocalDate.ofEpochDay(bar.from)
                val description = bar.dateLabel(monthly) + " · " + statsSummary(bar.elapsed, bar.plays)
                Column(Modifier.width(cell).clip(shape)
                    .background(accent.copy(alpha = if (active) .12f else 0f))
                    .selectable(active, onClick = { pick(bar.from) }).semantics { contentDescription = description }
                    .testTag("stats-bar-" + bar.from).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val value = bar.value(count)
                    Box(Modifier.height(120.dp).width(24.dp).clip(shape).background(accent.copy(alpha = .07f)),
                        contentAlignment = Alignment.BottomCenter) {
                        if (value > 0) Box(Modifier.fillMaxWidth().height((120f * value / maximum).dp.coerceAtLeast(3.dp))
                            .clip(shape).background(accent.copy(alpha = if (active || focus == null) .94f else .44f)))
                    }
                    ScriptText(mask.format(date), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.caption,
                        color = if (active) accent else supportingColor(), maxLines = 1)
                }
            }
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
