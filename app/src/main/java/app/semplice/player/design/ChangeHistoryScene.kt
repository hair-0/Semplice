package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.PromptKind
import app.semplice.player.data.AiHistory
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

@Composable internal fun ChangeHistoryScene(model: MainViewModel, bottom: Dp) {
    val journal = model.changeJournal
    val events by journal.events.collectAsStateWithLifecycle(emptyList())
    val meter = model.aiTools.profiles.meter
    val config by meter.options.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val authorize = rememberAiWriteAuthorization()
    var settings by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(emptyList<AiHistory>()) }
    var busy by remember { mutableStateOf(false) }
    var failures by remember { mutableIntStateOf(0) }
    fun handle(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { busy = false }
        }
    }
    LaunchedEffect(journal) { journal.prune() }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FoldPill(stringResource(R.string.epsilon_retention), settings, { settings = !settings })
            if (settings) {
                ScriptText(stringResource(R.string.epsilon_history_hint), style = MaterialTheme.typography.caption)
                var days by remember(config.days) { mutableStateOf(config.days.toString()) }
                var size by remember(config.limitMiB) { mutableStateOf(config.limitMiB.toString()) }
                NumberInput(days, R.string.epsilon_days) { days = it }
                NumberInput(size, R.string.epsilon_size) { size = it }
                PrimaryAction(stringResource(R.string.save),
                    (days.toIntOrNull() ?: 0) in 1..365 && (size.toIntOrNull() ?: 0) in 8..1024, busy = busy) {
                    handle {
                        meter.update { it.copy(days = days.toInt(), limitMiB = size.toInt()) }
                        journal.prune()
                        settings = false
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failures > 0) ScriptText(stringResource(R.string.epsilon_conflicts, failures), color = MaterialTheme.colors.error)
            if (events.isEmpty()) ScriptText(stringResource(R.string.epsilon_none))
            else TextButton({ clear = true }, enabled = !busy) { ScriptText(stringResource(R.string.epsilon_discard_history)) }
        }
        items(events, key = { it.seq }) { row ->
            val title = when (row.kind) {
                "LANGUAGE" -> R.string.prompt_translate
                else -> PromptKind.entries.find { it.name == row.kind }?.label ?: R.string.ai_tools
            }
            ScriptText(row.title, style = MaterialTheme.typography.subtitle1)
            ScriptText(listOf(stringResource(title), row.model, row.source, DateFormat.getDateTimeInstance().format(Date(row.at)))
                .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.caption, color = supportingColor())
            if (row.kind == "ARCHIVED") ScriptText(stringResource(R.string.epsilon_archived), style = MaterialTheme.typography.caption)
            else Row {
                TextButton({ pending = listOf(row) }, enabled = !busy) { ScriptText(stringResource(R.string.epsilon_undo_action)) }
                if (row.batch.isNotEmpty()) TextButton({ handle { pending = journal.targets(row, true) } }, enabled = !busy) {
                    ScriptText(stringResource(R.string.epsilon_undo_batch))
                }
            }
            Divider()
        }
    }
    if (clear) GlassAlert({ clear = false }, confirmButton = {
        PillAction({ clear = false; handle { journal.clear() } }) { ScriptText(stringResource(R.string.epsilon_discard_history)) }
    }, text = { ScriptText(stringResource(R.string.epsilon_clear_hint)) })
    if (pending.isNotEmpty()) {
        val rows = pending
        val disk = rows.any { it.file }
        var accepted by remember(rows) { mutableStateOf(false) }
        GlassAlert({ pending = emptyList() }, title = { ScriptText(stringResource(R.string.epsilon_undo_action)) },
            text = {
                TrackedColumn(Modifier.heightIn(max = 370.dp)) {
                    item { ScriptText(stringResource(R.string.epsilon_undo_hint)) }
                    if (disk) item {
                        SwitchRow(stringResource(R.string.epsilon_disk_ok), stringResource(R.string.epsilon_disk),
                            accepted, true, "allow-undo-files") { accepted = it }
                    }
                    items(rows, key = { it.seq }) { row ->
                        val detail by produceState<Pair<String, Boolean>?>(null, row) {
                            value = try { journal.preview(row) } catch (c: CancellationException) { throw c }
                            catch (_: Exception) { "" to false }
                        }
                        ScriptText(row.title, style = MaterialTheme.typography.subtitle1)
                        detail?.let { (summary, safe) ->
                            ScriptText(summary)
                            if (!safe) ScriptText(stringResource(R.string.epsilon_conflict), color = MaterialTheme.colors.error)
                        }
                    }
                }
            }, confirmButton = {
                PillAction({
                    pending = emptyList()
                    handle {
                        failures = journal.undo(rows, authorize)
                        if (failures == 0) model.showMessage(R.string.epsilon_undone)
                    }
                }, enabled = !disk || accepted) { ScriptText(stringResource(R.string.epsilon_disclose)) }
            }, dismissButton = { TextButton({ pending = emptyList() }) { ScriptText(stringResource(R.string.cancel)) } })
    }
}
