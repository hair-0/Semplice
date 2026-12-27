package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.QueueSet
import app.semplice.player.playback.QueuePreview
import app.semplice.player.sempliceGraph
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SavedQueueList(model: MainViewModel, bottom: Dp, restored: () -> Unit = {}) {
    val t = labels()
    val store = LocalContext.current.sempliceGraph.savedQueues
    val saved by store.queues.collectAsStateWithLifecycle(emptyList())
    val now by model.playback.now.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<QueueSet?>(null) }
    var preview by remember { mutableStateOf<QueuePreview?>(null) }
    var problem by remember { mutableStateOf(false) }
    fun perform(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = false
        scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem = true; preview = null; removing = null }
            finally { busy = false }
        }
    }
    val date = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    LazyColumn(Modifier.fillMaxSize().testTag("saved-queues"),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom + 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillAction({ naming = true }, Modifier.testTag("queue-snapshot-save"), enabled = !busy && now.song != null) {
                    ScriptText(t("保存当前队列", "Save current queue"))
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (problem) ScriptText(t("队列已变化或暂不可用，请重新核对。", "Queue changed or unavailable. Review it again."),
                    color = MaterialTheme.colors.error)
                ScriptText(t("保存播放顺序、重复曲目和播放进度。恢复前可核对缺失歌曲，恢复后保持暂停。",
                    "Save order, duplicates and position. Review missing tracks before restoring. Playback stays paused."),
                    style = MaterialTheme.typography.body2, color = supportingColor())
            }
        }
        items(saved, key = { it.id }) { entry ->
            Row(Modifier.fillMaxWidth().glassCard().clickable(enabled = !busy) {
                perform { preview = store.preview(entry.id) }
            }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ScriptText(entry.title, style = MaterialTheme.typography.subtitle1)
                    ScriptText(date.format(Instant.ofEpochMilli(entry.created)) +
                        if (entry.shuffle) t("  ·  随机", "  ·  Shuffle") else "",
                        color = supportingColor(), style = MaterialTheme.typography.caption)
                }
                SmallAction({ removing = entry }, enabled = !busy) { ScriptText(t("删除", "Delete")) }
            }
        }
    }
    if (naming) InputDialog(t("保存当前队列", "Save current queue"), t("队列名", "Queue name"),
        stringResource(R.string.save), initial = now.song?.title.orEmpty().take(80), onClose = { naming = false }) { title ->
        naming = false
        perform { store.save(title) }
    }
    removing?.let { row ->
        GlassAlert({ removing = null }, title = { ScriptText(t("删除保存的队列？", "Delete saved queue?")) },
            text = { ScriptText(row.title) }, confirmButton = { PillAction({
                removing = null
                perform { store.delete(row.id) }
            }) { ScriptText(t("删除", "Delete")) } },
            dismissButton = { SmallAction({ removing = null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
    preview?.let { row ->
        GlassAlert({ if (!busy) preview = null }, title = { ScriptText(row.saved.title) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ScriptText(t("可播放 ", "Available ") + row.available + " / " + row.total)
                if (row.available > 0) ScriptText(row.nextTitle + " · " + formatTime(row.position))
                if (row.offlineCopies > 0) ScriptText(t("优先使用已下载版本 ", "Using downloaded copies · ") + row.offlineCopies)
                if (row.available < row.total) {
                    ScriptText(t("跳过暂不可用的曲目 ", "Skipping unavailable tracks · ") + (row.total - row.available))
                    row.missing.forEach { track ->
                        val reason = if (track.online) t("请检查来源插件及其权限", "Check the source plugin and permissions")
                            else t("请检查文件或重新扫描曲库", "Check the file or rescan the library")
                        ScriptText(listOf(track.title, reason).filter(String::isNotBlank).joinToString(" · "),
                            color = supportingColor())
                    }
                }
                ScriptText(t("将替换当前队列，保持暂停。", "Replaces your current queue and stays paused."))
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = { PillAction({
            perform { model.restoreSavedQueue(row); preview = null; restored() }
        }, Modifier.testTag("queue-snapshot-restore"), enabled = !busy && now.connected && row.available > 0) {
            ScriptText(t("恢复队列", "Restore queue"))
        } }, dismissButton = { SmallAction({ preview = null }, enabled = !busy) { ScriptText(stringResource(R.string.cancel)) } })
    }
}
