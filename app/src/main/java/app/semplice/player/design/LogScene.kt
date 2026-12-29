package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.data.ExportCheckException
import app.semplice.player.data.stageExport
import app.semplice.player.data.LocalLog
import app.semplice.player.data.LogEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LogScene(log: LocalLog, bottom: Dp, onFailure: () -> Unit) {
    val t = labels()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember(log) { mutableStateOf<List<LogEntry>>(emptyList()) }
    var incomplete by remember(log) { mutableStateOf(false) }
    var module by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<List<LogEntry>?>(null) }

    suspend fun reload() {
        busy = true
        failed = false
        incomplete = false
        try {
            val snapshot = log.read()
            entries = snapshot.entries
            incomplete = snapshot.incomplete
            if (entries.none { it.module == module }) module = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            entries = emptyList()
            failed = true
        } finally {
            busy = false
        }
    }
    LaunchedEffect(log) { reload() }
    val modules = remember(entries) { entries.map { it.module }.distinct().sorted() }
    val visible = remember(entries, module) {
        if (module == null) entries else entries.filter { it.module == module }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = pending
        pending = null
        if (uri != null) scope.launch {
            busy = true
            try {
                // Export exactly the rows selected before opening the system picker.
                val rows = requireNotNull(snapshot)
                withContext(Dispatchers.IO) {
                    context.stageExport(uri) { stream ->
                        stream.bufferedWriter().use { out ->
                            for (row in rows) out.appendLine(row.line())
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExportCheckException) {
                android.widget.Toast.makeText(context, e.messageId, android.widget.Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                onFailure()
            } finally { busy = false }
        }
    }
    val enabled = !busy && pending == null
    if (confirm) ConfirmDialog(stringResource(R.string.clear_log),
        t("将删除所有模块的本地日志，已导出的副本不受影响。", "Delete local logs for all modules? Exported copies will stay intact."),
        { confirm = false }, {
            confirm = false
            scope.launch {
                busy = true
                try { log.clear() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { onFailure() }
                reload()
            }
        }, R.string.clear_log)

    TrackedColumn(Modifier.fillMaxSize().testTag("diagnostic-list"),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom + 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction({
                    pending = visible
                    try { save.launch("Semplice.log") }
                    catch (_: Exception) { pending = null; onFailure() }
                }, Modifier.testTag("diagnostic-export"), enabled = enabled && visible.isNotEmpty()) {
                    ScriptText(stringResource(R.string.export_log) + " (" + visible.size + ")")
                }
                SmallAction({ confirm = true }, Modifier.testTag("diagnostic-clear"),
                    enabled = enabled && (entries.isNotEmpty() || failed || incomplete)) {
                    ScriptText(stringResource(R.string.clear_log))
                }
                GlyphButton(Glyph.Reload, t("刷新", "Refresh"), { scope.launch { reload() } },
                    Modifier.testTag("diagnostic-refresh"), enabled = enabled)
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (failed) item {
            ScriptText(t("读取日志失败，请刷新重试。", "Could not read the log. Refresh to retry."),
                color = MaterialTheme.colors.error)
        }
        else if (incomplete) item {
            ScriptText(t("已跳过损坏或过长的旧记录。", "Skipped damaged or oversized older records."),
                style = MaterialTheme.typography.caption, color = supportingColor())
        }
        else if (entries.isEmpty() && !busy) item {
            ScriptText(t("暂无日志", "No log entries"), Modifier.testTag("diagnostic-empty"))
        }
        if (modules.size > 1) item {
            BubbleTabs(listOf(t("全部", "All")) + modules, modules.indexOf(module) + 1, enabled) {
                module = modules.getOrNull(it - 1)
            }
        }
        if (visible.isNotEmpty()) item {
            ScriptText(t("最近的事件在前，时间为 UTC。仅导出当前筛选的记录。",
                "Newest first, in UTC. Export includes only the filtered entries."),
                style = MaterialTheme.typography.caption, color = supportingColor())
        }
        items(visible.asReversed()) { entry ->
            Column(Modifier.fillMaxWidth().glassCard().padding(12.dp)) {
                ScriptText(entry.module + " · " + entry.code, style = MaterialTheme.typography.body2)
                ScriptText(entry.time, color = supportingColor(), style = MaterialTheme.typography.caption)
            }
        }
    }
}
