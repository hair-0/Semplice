package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import app.semplice.player.data.AiUsage
import app.semplice.player.sempliceGraph
import java.time.*
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

private fun cost(n: Double) = "%.5f".format(Locale.US, n)
private fun number(value: String) = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1e9 }

@Composable internal fun AiStatisticsScene(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    val context = LocalContext.current
    val records = context.sempliceGraph.db.aiRecords()
    val meter = model.aiTools.profiles.meter
    val config by meter.options.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var period by rememberSaveable { mutableIntStateOf(7) }
    var metric by rememberSaveable { mutableIntStateOf(0) }
    val today by produceState(LocalDate.now()) {
        while (isActive) { delay(60_000); value = LocalDate.now() }
    }
    val month = today.withDayOfMonth(1).startMs()
    val since = if (period == 0) today.withDayOfMonth(1).minusMonths(11).startMs() else today.minusDays(period - 1L).startMs()
    val entries by remember(records, month, since) { records.observe(minOf(month, since)) }.collectAsStateWithLifecycle(emptyList())
    val rows = remember(entries, since) { entries.filter { it.at >= since } }
    var clear by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
                        var offset = 0
                        while (true) {
                            ensureActive()
                            val batch = records.page(offset)
                            if (batch.isEmpty()) break
                            batch.forEach { out.appendLine(Json.encodeToString(it)) }
                            offset += batch.size
                        }
                    }
                }
                model.showMessage(R.string.backup_ok)
            } catch (c: CancellationException) { throw c } catch (_: Exception) { model.showMessage(R.string.action_failed) }
        }
    }
    TopLine(stringResource(R.string.epsilon_ai_statistics), back)
    EpsilonTabs(listOf(R.string.epsilon_statistics, R.string.epsilon_price, R.string.epsilon_undo), tab) { tab = it }
    if (tab == 2) { ChangeHistoryScene(model, bottom); return }
    val padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp, top = 8.dp)
    if (tab == 1) {
        val names = remember(entries, config.rates) { (entries.map { priceKey(it.provider, it.model) } + config.rates.keys).distinct() }
        val models by produceState(listOf<String>()) {
            val profile = model.aiTools.profiles
            value = profile.publicSettings().profiles.map { priceKey(it.vendor.label, it.model) } +
                listOfNotNull(profile.audioProfile()?.let { priceKey(it.speech?.title ?: it.vendor.label, it.model) })
        }
        TrackedColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                ScriptText(stringResource(R.string.epsilon_pricing_hint))
                var budget by remember(config.budget) { mutableStateOf(config.budget.toString()) }
                NumberInput(budget, R.string.epsilon_budget) { budget = it }
                PrimaryAction(stringResource(R.string.save), number(budget) != null) {
                    meter.update { it.copy(budget = requireNotNull(number(budget))) }
                    model.showMessage(R.string.ai_saved)
                }
            }
            items((models + names).distinct(), key = { it }) { key ->
                val rate = config.rates[key] ?: AiRate()
                var expanded by remember { mutableStateOf(false) }
                FoldPill(key, expanded, { expanded = !expanded })
                if (expanded) {
                    var input by remember(rate) { mutableStateOf(rate.input?.toString().orEmpty()) }
                    var output by remember(rate) { mutableStateOf(rate.output?.toString().orEmpty()) }
                    var audio by remember(rate) { mutableStateOf(rate.audioMinute?.toString().orEmpty()) }
                    NumberInput(input, R.string.epsilon_price_in) { input = it }
                    NumberInput(output, R.string.epsilon_price_out) { output = it }
                    NumberInput(audio, R.string.epsilon_price_audio) { audio = it }
                    PrimaryAction(stringResource(R.string.save), key.length <= 300 && (key in config.rates || config.rates.size < 500)
                        && listOf(input, output, audio).all { it.isBlank() || number(it) != null }) {
                        val next = AiRate(number(input), number(output), number(audio))
                        meter.update { it.copy(rates = if (next == AiRate()) it.rates - key else it.rates + (key to next)) }
                        expanded = false
                    }
                }
            }
        }
        return
    }
    val monthRows = remember(entries, month) { entries.filter { it.at >= month } }
    val spent = monthRows.sumOf { it.cost ?: 0.0 }
    val providers = remember(rows) { rows.groupingBy { it.provider }.eachCount().toList().sortedByDescending { it.second } }
    val colors = listOf(LocalDecorativeAccent.current, androidx.compose.ui.graphics.Color(0xff00a898),
        androidx.compose.ui.graphics.Color(0xffbc81dd), androidx.compose.ui.graphics.Color(0xffda8839))
    val bad = rows.filter { it.failure != null }
    val unknown = stringResource(R.string.epsilon_unknown)
    fun total(values: List<Long?>) = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()?.toString() ?: unknown
    TrackedColumn(Modifier.testTag("ai-stats"), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { SwitchRow(stringResource(R.string.epsilon_usage_toggle), stringResource(R.string.epsilon_usage_hint),
            config.enabled, true, "ai-meter") { v -> meter.update { it.copy(enabled = v) } } }
        item {
            EpsilonTabs(listOf(R.string.stats_today, R.string.stats_week, R.string.stats_month, R.string.epsilon_year),
                listOf(1, 7, 30, 0).indexOf(period)) { period = listOf(1, 7, 30, 0)[it] }
            EpsilonTabs(listOf(R.string.epsilon_calls, R.string.epsilon_tokens, R.string.epsilon_latency), metric) { metric = it }
            val groups = remember(period, rows, today, metric) {
                val byDate = rows.groupBy { event ->
                    val day = Instant.ofEpochMilli(event.at).atZone(ZoneId.systemDefault()).toLocalDate()
                    if (period == 0) day.withDayOfMonth(1) else day
                }
                List(if (period == 0) 12 else period) { i ->
                    val date = if (period == 0) today.withDayOfMonth(1).minusMonths(11L - i) else today.minusDays(period - i - 1L)
                    val events = byDate[date].orEmpty()
                    val first = when (metric) {
                        0 -> events.size.toFloat()
                        1 -> events.sumOf { it.input ?: 0L }.toFloat()
                        else -> if (events.isEmpty()) 0f else events.sumOf { it.elapsed }.toFloat() / events.size
                    }
                    Triple(date, first, if (metric == 1) events.sumOf { it.output ?: 0L }.toFloat() else 0f)
                }
            }
            val maximum = groups.maxOf { it.second + it.third }.coerceAtLeast(1f)
            Canvas(Modifier.fillMaxWidth().height(116.dp).padding(vertical = 8.dp)) {
                val step = size.width / groups.size
                val width = minOf(step * .66f, 32.dp.toPx())
                groups.forEachIndexed { i, (_, primary, secondary) ->
                    val x = (i + .5f) * step - width / 2
                    val h = size.height * primary / maximum
                    val h2 = size.height * secondary / maximum
                    drawRect(colors[0], Offset(x, size.height - h), Size(width, h))
                    drawRect(colors[1], Offset(x, size.height - h - h2), Size(width, h2))
                }
            }
            ScriptText("${groups.first().first}  —  ${groups.last().first}", style = MaterialTheme.typography.caption)
            Divider(Modifier.padding(vertical = 8.dp))
            Stat(R.string.epsilon_calls, rows.size.toString())
            Stat(R.string.epsilon_success, if (rows.isEmpty()) unknown else "${(rows.size - bad.size) * 100 / rows.size}%")
            Stat(R.string.epsilon_latency, if (rows.isEmpty()) unknown else "${rows.sumOf { it.elapsed } / rows.size} ms")
            Stat(R.string.epsilon_in_out, total(rows.map { it.input }) + " / " + total(rows.map { it.output }))
            Stat(R.string.epsilon_cached, total(rows.map { it.cached }))
            Stat(R.string.epsilon_speech_min, "%.2f".format(rows.sumOf { it.audioMs } / 60_000.0))
            Stat(R.string.epsilon_estimated, rows.mapNotNull { it.cost }.takeIf { it.isNotEmpty() }?.let { cost(it.sum()) } ?: unknown)
            Stat(R.string.epsilon_month, if (monthRows.none { it.cost != null }) unknown else cost(spent) +
                if (config.budget > 0) " / " + cost(config.budget) else "")
            if (config.budget > 0) LinearProgressIndicator((spent / config.budget).toFloat().coerceIn(0f,1f), Modifier.fillMaxWidth())
            ScriptText(stringResource(R.string.epsilon_incomplete), style = MaterialTheme.typography.caption, color = supportingColor())
        }
        if (providers.isNotEmpty()) item {
            ScriptText(stringResource(R.string.epsilon_by_vendor), style = MaterialTheme.typography.subtitle1)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Canvas(Modifier.size(96.dp).padding(10.dp)) {
                    var angle = -90f
                    providers.forEachIndexed { i, (_, count) ->
                        val arc = 360f * count / rows.size
                        drawArc(colors[i % colors.size], angle, arc, false, style = Stroke(12.dp.toPx()))
                        angle += arc
                    }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    providers.forEachIndexed { i, (name, n) ->
                        Row { ScriptText("●  ", color = colors[i % colors.size]); ScriptText("$name · $n") }
                    }
                }
            }
        }
        listOf(R.string.epsilon_by_model to rows.groupingBy { it.model }.eachCount(),
            R.string.epsilon_by_task to rows.groupingBy { it.task }.eachCount(),
            R.string.epsilon_failures to bad.groupingBy { it.failure.orEmpty() }.eachCount()).forEach { (label, counts) ->
            if (counts.isNotEmpty()) {
                item { ScriptText(stringResource(label), style = MaterialTheme.typography.subtitle1) }
                items(counts.toList().sortedByDescending { it.second }) { (name, n) ->
                    val kind = if (label == R.string.epsilon_by_task) PromptKind.entries.find { it.name == name } else null
                    val caption = if (kind != null) stringResource(kind.label) else name
                    Row { ScriptText(caption, Modifier.weight(1f)); ScriptText(n.toString()) }
                    LinearProgressIndicator(n.toFloat() / rows.size, Modifier.fillMaxWidth())
                }
            }
        }
        item { Row {
            TextButton({ export.launch("Semplice-AI-$today.jsonl") }) { ScriptText(stringResource(R.string.epsilon_usage_export)) }
            TextButton({ clear = true }) { ScriptText(stringResource(R.string.epsilon_usage_clear)) }
        } }
    }
    if (clear) GlassAlert({ clear = false }, confirmButton = {
        PillAction({ clear = false; scope.launch { records.clearUsage() } }) { ScriptText(stringResource(R.string.epsilon_usage_clear)) }
    }, text = { ScriptText(stringResource(R.string.epsilon_usage_clear_hint)) })
}

@Composable internal fun EpsilonTabs(labels: List<Int>, selected: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, resource -> ChoicePill(stringResource(resource), selected == index, { change(index) }) }
    }
}

@Composable internal fun NumberInput(value: String, label: Int, edit: (String) -> Unit) {
    OutlinedTextField(value, { edit(it.take(15)) }, Modifier.fillMaxWidth(), label = { ScriptText(stringResource(label)) },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
        singleLine = true)
}

@Composable private fun Stat(label: Int, value: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        ScriptText(stringResource(label), Modifier.weight(1f))
        ScriptText(value, style = MaterialTheme.typography.subtitle2)
    }
}

@Composable internal fun AiAssignments(model: MainViewModel, revision: Any?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val profiles = model.aiTools.profiles
    val config by profiles.meter.options.collectAsStateWithLifecycle()
    val options by produceState(emptyList<AiProfileInfo>(), revision, expanded) {
        if (expanded) value = AiVendor.entries.map { profiles.info(it) }.filter { it.configured }
    }
    FoldPill(stringResource(R.string.epsilon_task_models), expanded, { expanded = !expanded })
    if (!expanded) return
    ScriptText(stringResource(R.string.epsilon_task_hint), style = MaterialTheme.typography.caption)
    for (task in listOf(PromptKind.METADATA, PromptKind.COVER, PromptKind.LYRICS, PromptKind.SEARCH,
        PromptKind.FORMAT, PromptKind.ASSIST, PromptKind.ARTIST, PromptKind.READING, PromptKind.GLOSS, PromptKind.WORD_TIMING)) {
        var choose by remember { mutableStateOf(false) }
        val selected = config.assignments[task.name]
        Box {
            TextButton({ choose = true }) {
                ScriptText(stringResource(task.label) + " · " + (selected?.label ?: stringResource(R.string.epsilon_active)))
            }
            GlassMenu(choose, { choose = false }) {
                DropdownMenuItem({ profiles.meter.update { it.copy(assignments = it.assignments - task.name) }; choose = false }) {
                    ScriptText(stringResource(R.string.epsilon_active))
                }
                options.forEach { p ->
                    DropdownMenuItem({
                        profiles.meter.update { it.copy(assignments = it.assignments + (task.name to p.vendor)) }
                        choose = false
                    }) { ScriptText(p.vendor.label + " · " + p.model) }
                }
            }
        }
    }
}
