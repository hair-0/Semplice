package app.semplice.player.design

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.material.Checkbox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.library.TrackOrder
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadStage

@Composable
internal fun DownloadsScene(model: MainViewModel, bottom: Dp) {
    val tasks by model.pluginDownloads.collectAsStateWithLifecycle()
    val publications by model.coverPublications.collectAsStateWithLifecycle(emptyList())
    val byTrack = remember(publications) { publications.associateBy { it.trackKey } }
    val historyCount by model.downloadHistoryCount.collectAsStateWithLifecycle(0)
    val config by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = "downloads:history"
    val order = listOrder(model, scope, TrackOrder.RECENT)
    val ranks = listRanks(model, scope)
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var clearAll by rememberSaveable { mutableStateOf(false) }
    var checkCopy by remember { mutableStateOf<DownloadTask?>(null) }
    checkCopy?.let { task ->
        val plugins by model.scripts.store.installed.collectAsStateWithLifecycle()
        val provider = plugins.firstOrNull { it.enabled && it.signed && it.manifest.id == "youtube" }
        val track = app.semplice.player.plugins.onlineMediaId(task.sourceId + ":" + task.trackId)
        if (provider != null && track != null) {
            val input = kotlinx.serialization.json.buildJsonObject {
                put("sourceId", kotlinx.serialization.json.JsonPrimitive(track.sourceId))
            }
            androidx.activity.compose.BackHandler { checkCopy = null }
            PluginPage(provider, model, bottom, { checkCopy = null }, initialMethod="commons", initialData=input)
            return
        }
        androidx.compose.runtime.LaunchedEffect(task.token) { checkCopy = null }
    }
    val (active, finished) = remember(tasks) { tasks.partition { it.state in activeStages } }
    val history = rememberCollectionOrder(finished, ranks, order, DownloadTask::trackId, DownloadTask::title).entries
    val eligible = remember(tasks) { tasks.mapTo(linkedSetOf()) { it.token } }
    val forDelete = remember(tasks, selected) { tasks.filter { it.token in selected } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (editing) R.string.download_select_records else R.string.download_records), Modifier.weight(1f),
            color = supportingColor())
        if (editing) {
            GlyphButton(Glyph.Trash, stringResource(R.string.delete_records), { confirm = true }, enabled = forDelete.isNotEmpty(),
                modifier = Modifier.testTag("download-delete-selected"))
            SmallAction({ editing = false; selected = emptySet() }) { Text(stringResource(R.string.done)) }
        } else {
            GlyphButton(Glyph.Trash, stringResource(R.string.clear_history), { clearAll = true }, enabled = historyCount > 0,
                modifier = Modifier.testTag("downloads-clear-history"))
            ListOrderButton(model, scope, order, recentOption = true) { history.map { OrderRow(it.trackId, it.title) } }
            GlyphButton(Glyph.Edit, stringResource(R.string.download_select_records), { editing = true; selected = eligible },
                Modifier.testTag("download-edit-records"), enabled = tasks.isNotEmpty())
        }
    }
    if (editing) SelectAll(forDelete.size, eligible.size,
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).testTag("download-select-all")) {
        selected = if (it) eligible else emptySet()
    }
    if (!editing && publications.isNotEmpty()) DownloadPictureChecks(model, publications)
    LibraryItems(active + history, bottom, { it.sourceId + "/" + it.trackId }, Modifier.fillMaxWidth().testTag("plugin-downloads"),
        empty = { EmptyScene(Glyph.DownloadManager, stringResource(R.string.download_empty)) },
        header = if (active.isEmpty()) null else ({
            SectionHeader(stringResource(R.string.download_in_progress) + " · " + active.size, Modifier.padding(horizontal = 20.dp))
        })) { task ->
            if (active.isNotEmpty() && task.token == history.firstOrNull()?.token) {
                SectionHeader(stringResource(R.string.download_records) + " · " + history.size, Modifier.padding(horizontal = 20.dp))
            }
            val state = task.state
            val checked = task.token in selected
            val toggle = { selected = if (checked) selected - task.token else selected + task.token }
            Column(Modifier.fillMaxWidth().then(if (editing) Modifier.clickable(onClick = toggle) else Modifier)
                .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (editing) Checkbox(checked, { toggle() }, Modifier.testTag("download-select:" + task.trackId))
                    Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                    if (!editing && state !in activeStages) {
                        val pinned = ranks[task.trackId]?.pinned == true
                        if (pinned) GlyphIcon(Glyph.Pin, size = 15.dp)
                        PinOnlyMenu(pinned) { model.togglePin(scope, task.trackId) }
                    }
                }
                val origin = listOfNotNull(task.artist.takeIf(String::isNotBlank), task.sourceId.removePrefix("plugin:"),
                    task.received.takeIf { state == DownloadStage.COMPLETE && it > 0 }?.let { Formatter.formatFileSize(context, it) })
                Text(origin.joinToString(" · "), color = supportingColor(), style = MaterialTheme.typography.body2)
                val status = when (state) {
                    DownloadStage.QUEUED -> R.string.download_queued
                    DownloadStage.DOWNLOADING -> R.string.download_active
                    DownloadStage.FINISHING -> R.string.download_finishing
                    DownloadStage.COMPLETE -> R.string.bili_downloaded
                    DownloadStage.CANCELLED -> R.string.download_cancelled
                    DownloadStage.FAILED -> when (task.error) {
                        DownloadError.RATE_LIMITED.name -> R.string.bili_limited
                        DownloadError.STORAGE.name -> R.string.download_storage
                        DownloadError.FILE_REMOVED.name -> R.string.download_local_removed
                        DownloadError.INVALID_AUDIO.name -> R.string.download_invalid_audio
                        DownloadError.FILE_LIMIT.name -> R.string.download_size_limit
                        DownloadError.SOURCE_UNAVAILABLE.name -> R.string.source_audio_missing
                        DownloadError.SOURCE_RESTRICTED.name -> R.string.source_audio_restricted
                        DownloadError.SOURCE_PROTOCOL.name -> R.string.source_audio_protocol
                        DownloadError.SOURCE_LOGIN.name -> R.string.source_audio_login
                        DownloadError.SOURCE_VERIFY.name -> R.string.source_audio_verify
                        DownloadError.SOURCE_REGION.name -> R.string.source_audio_region
                        DownloadError.TIMEOUT.name -> R.string.source_audio_timeout
                        DownloadError.TRANSFER.name -> R.string.source_audio_transfer
                        DownloadError.SERVER.name -> R.string.source_audio_server
                        else -> R.string.download_failed
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(status), Modifier.weight(1f), style = MaterialTheme.typography.body2, color = supportingColor())
                    if (!editing) when (state) {
                        DownloadStage.QUEUED, DownloadStage.DOWNLOADING ->
                            SmallAction(onClick = { model.cancelDownload(task) }) { Text(stringResource(R.string.cancel)) }
                        DownloadStage.FAILED, DownloadStage.CANCELLED ->
                            SmallAction(onClick = { model.retryDownload(task) }, enabled = config.sourceEnabled(task.sourceId.removePrefix("plugin:"))) { Text(stringResource(R.string.retry)) }
                        DownloadStage.COMPLETE ->
                            SmallAction(onClick = { model.playDownload(task) }) { Text(stringResource(R.string.play)) }
                        DownloadStage.FINISHING -> Unit
                    }
                }
                if (state == DownloadStage.COMPLETE) byTrack[task.trackKey]?.let { row ->
                    SourcePictureStatus(row)
                }
                if (app.semplice.player.downloads.CommonsAudio.selectedPage(task.url) != null) {
                    Text(stringResource(R.string.commons_source), style = MaterialTheme.typography.caption)
                }
                if (!editing && config.youtubeEnabled && state == DownloadStage.FAILED && task.sourceId == "plugin:youtube" &&
                    task.error in setOf(DownloadError.SOURCE_RESTRICTED.name, DownloadError.SOURCE_PROTOCOL.name, DownloadError.SOURCE_UNAVAILABLE.name)) {
                    PillAction(onClick = { checkCopy = task }) { Text(stringResource(R.string.commons_lookup)) }
                }
                if (state == DownloadStage.DOWNLOADING) {
                    if (task.total > 0) {
                        LinearProgressIndicator((task.received.toDouble() / task.total).toFloat().coerceIn(0f, 1f),
                            Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_downloading, Formatter.formatFileSize(context, task.received),
                            Formatter.formatFileSize(context, task.total)), Modifier.padding(top = 5.dp),
                            style = MaterialTheme.typography.caption)
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            Divider()
    }
    if (clearAll) ConfirmDialog(stringResource(R.string.clear_history), stringResource(R.string.download_clear_all_hint),
        onClose = { clearAll = false }, confirm = { clearAll = false; model.clearDownloadHistory() })
    if (confirm) ConfirmDialog(stringResource(R.string.delete_records),
        stringResource(if (forDelete.any { it.state in activeStages }) R.string.download_delete_active
            else R.string.download_delete_hint),
        onClose = { confirm = false }, confirm = {
            model.deleteDownloadRecords(forDelete)
            confirm = false; selected = emptySet(); editing = false
        })
}
private val activeStages = setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING)
