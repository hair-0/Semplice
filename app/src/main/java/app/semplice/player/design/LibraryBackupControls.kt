package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*
import app.semplice.player.sempliceGraph
import app.semplice.player.library.Track
import java.time.LocalDate
import kotlinx.coroutines.*

private val sections = listOf(R.string.epsilon_archive_config, R.string.epsilon_archive_lists,
    R.string.epsilon_archive_meta, R.string.epsilon_archive_lyrics, R.string.epsilon_archive_art,
    R.string.epsilon_archive_history, R.string.epsilon_archive_ai)
private fun BackupOptions.flags() = booleanArrayOf(config, favorites, metadata, lyrics, art, history, ai)

@Composable internal fun LibraryBackupControls(model: MainViewModel) {
    val transfer = model.libraryTransfer
    val state by transfer.state.collectAsStateWithLifecycle()
    val busy = state.busy
    val progress by transfer.progress.collectAsStateWithLifecycle()
    var stored by rememberSaveable { mutableStateOf(BooleanArray(sections.size) { true }) }
    val flags = if (stored.size == sections.size) stored else stored.copyOf(sections.size)
    var section by rememberSaveable { mutableIntStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val entries by model.playlists.collectAsStateWithLifecycle()
    val playlists = remember(entries) { entries.distinctBy { it.id } }
    val selected = playlists.find { it.id == selectedId }
    val save = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) transfer.export(uri,
            BackupOptions(flags[0], flags[1], flags[2], flags[3], flags[4], flags[5], flags[6]))
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) transfer.inspect(uri)
    }
    val openLists = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) transfer.inspect(uri, listsFromZipOnly = true)
    }
    val playlist = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) transfer.inspect(uri, playlist = true)
    }
    val saveList = rememberLauncherForActivityResult(CreateDocument("audio/x-mpegurl")) { uri ->
        val id = selectedId
        if (uri != null && id != null) transfer.playlist(uri, id)
    }
    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (busy && state.preview == null) TransferProgress(progress, transfer::cancel)
        FoldPill(stringResource(R.string.epsilon_library_backup), section == 1,
            { if (!busy) section = if (section == 1) 0 else 1 }, Modifier.fillMaxWidth())
        if (section == 1) {
            ScriptText(stringResource(R.string.epsilon_library_transfer), style = MaterialTheme.typography.body2)
            SelectAll(flags.count { it }, flags.size, Modifier.fillMaxWidth().testTag("backup-select-all"), !busy) { all ->
                stored = BooleanArray(flags.size) { all }
            }
            sections.forEachIndexed { i, title ->
                SwitchRow(stringResource(title), null, flags[i], !busy, "backup-option-$i") { value ->
                    stored = flags.copyOf().also { it[i] = value }
                }
            }
            PrimaryAction(stringResource(R.string.epsilon_archive_export), !busy && flags.any { it },
                Modifier.fillMaxWidth(), busy = busy) { save.launch("Semplice-Library-${LocalDate.now()}.zip") }
            PillAction({ open.launch(arrayOf("application/zip", "application/octet-stream")) },
                Modifier.fillMaxWidth(), !busy) { ScriptText(stringResource(R.string.epsilon_archive_restore)) }
        }
        FoldPill(stringResource(R.string.epsilon_archive_m3u), section == 2,
            { if (!busy) section = if (section == 2) 0 else 2 }, Modifier.fillMaxWidth())
        if (section == 2) {
            ScriptText(stringResource(R.string.epsilon_archive_list_hint), style = MaterialTheme.typography.body2)
            PillAction({ openLists.launch(arrayOf("application/zip", "application/octet-stream")) },
                Modifier.fillMaxWidth(), !busy) { ScriptText(labels()("仅从备份恢复歌单", "Restore only playlists from ZIP")) }
            PrimaryAction(stringResource(R.string.epsilon_archive_playlist), !busy, Modifier.fillMaxWidth(), busy) {
                playlist.launch(arrayOf("*/*"))
            }
            var choose by remember { mutableStateOf(false) }
            if (playlists.isNotEmpty()) FoldPill(selected?.name ?: stringResource(R.string.epsilon_archive_select),
                choose, { if (!busy) choose = true }, Modifier.fillMaxWidth())
            if (choose) DetailPanel(stringResource(R.string.epsilon_archive_select), { choose = false }) {
                CandidateList(playlists, key = { it.id.toString() }) { index, entry ->
                    CandidateRow(index, playlists.size, entry.name, selected = entry.id == selectedId,
                        subtitle = pluralStringResource(R.plurals.track_count, entry.count, entry.count),
                        enabled = !busy && entry.count > 0) {
                        selectedId = entry.id
                        choose = false
                    }
                }
            }
            if (selected != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("m3u", "m3u8").forEach { ext ->
                    PillAction({ saveList.launch(selected.name.replace('/', '_') + "." + ext) },
                        Modifier.weight(1f), !busy && selected.count > 0) { ScriptText(ext.uppercase()) }
                }
            }
        }
    }
    state.preview?.let { data ->
        LibraryImportPreview(data, state, transfer, progress)
    }
}

@Composable
private fun TransferProgress(value: ArchiveProgress?, cancel: () -> Unit) {
    val t = labels()
    val current = value ?: ArchiveProgress(ArchivePhase.PREPARE)
    val label = when (current.phase) {
        ArchivePhase.PREPARE -> t("正在准备","Preparing")
        ArchivePhase.CHECK -> t("正在校验备份","Checking archive")
        ArchivePhase.EXPORT -> t("正在导出曲库","Exporting library")
        ArchivePhase.MATCH -> t("正在匹配本机歌曲","Matching local tracks")
        ArchivePhase.RESTORE -> t("正在恢复曲库","Restoring library")
        ArchivePhase.FINISH -> t("正在保存，请稍候","Saving changes")
    }
    Column(Modifier.fillMaxWidth().testTag("archive-progress"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (current.total > 0) {
            ScriptText("$label  ${current.done} / ${current.total}", style = MaterialTheme.typography.body2)
            LinearProgressIndicator((current.done.toFloat() / current.total).coerceIn(0f, 1f), Modifier.fillMaxWidth())
        } else {
            ScriptText(label, style = MaterialTheme.typography.body2)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (current.phase != ArchivePhase.FINISH) SmallAction(cancel) { ScriptText(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun LibraryImportPreview(data: RestorePreview, state: TransferState, transfer: LibraryTransfer, progress: ArchiveProgress?) {
    val t = labels()
    val busy = state.busy
    val choices = state.choices
    val export = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if (uri != null) transfer.exportMissing(uri)
    }
    val (review, skipped) = remember(data) {
        data.matches.filterNot { it.certain }.partition { it.candidates.isNotEmpty() }
    }
    val claimed = remember(data) {
        data.matches.asSequence().filter { it.certain }.mapNotNullTo(hashSetOf()) { it.candidates.singleOrNull()?.id }
    }
    var replace by remember(data) { mutableStateOf(false) }
    var showPlaylists by remember(data) { mutableStateOf(false) }
    var showSkipped by remember(data) { mutableStateOf(false) }
    var active by remember(data) { mutableStateOf<SongMatch?>(null) }
    val scroll = rememberLazyListState()
    val count = data.matches.size - review.size - skipped.size + choices.size
    val flags = data.options.flags()
    val editing = active
    if (editing != null) {
        val id = editing.original.id
        val reserved = remember(editing) { choices.filterKeys { it != id }.values.mapTo(hashSetOf()) { it.id } }
        MatchSelection(editing, choices[id], { it in claimed || it in reserved }, { active = null }) { chosen ->
            transfer.choose(id, chosen)
            active = null
        }
        return
    }
    DetailPanel(stringResource(R.string.epsilon_archive_preview), { if (!busy) transfer.discard() },
        modifier = Modifier.testTag("restore-preview"), footer = {
            if (busy) TransferProgress(progress, transfer::cancel)
            else PrimaryAction(stringResource(R.string.epsilon_archive_import), when {
                data.playlistOnly -> count > 0
                data.listsFromZipOnly -> data.lists.isNotEmpty()
                else -> flags.any { it }
            }) {
                transfer.confirm(replace)
            }
        }) {
        TrackedColumn(Modifier.fillMaxWidth(), state = scroll) {
            item("summary") {
                SectionHeader(stringResource(R.string.epsilon_archive_summary, count, data.matches.size, data.lists.size, data.conflicts))
                ScriptText(stringResource(R.string.epsilon_archive_notice), style = MaterialTheme.typography.body2,
                    color = supportingColor())
                if (data.offlineCount > 0) ScriptText(
                    t("其中 ${data.offlineCount} 首暂不可用，歌单会保留关联。",
                        "${data.offlineCount} unavailable tracks will stay linked to their playlists."),
                    style = MaterialTheme.typography.body2)
                if (!data.playlistOnly && data.lists.isNotEmpty()) ScriptText(
                    t("没有匹配曲目的歌单会保留名称、收藏状态和已有封面。",
                        "Playlists with no matches keep their names, stars and backed-up covers."),
                    style = MaterialTheme.typography.body2)
                if (count < data.matches.size) {
                    SmallAction({ export.launch("Semplice-Unmatched-${LocalDate.now()}.txt") }, enabled = !busy) {
                        ScriptText(t("导出未匹配清单","Export unmatched tracks"))
                    }
                }
                if (data.options.legacyCollections) ScriptText(
                    t("旧备份中的智能歌单和已保存队列将跳过。", "Smart playlists and saved queues will be skipped."),
                    style = MaterialTheme.typography.body2)
                if (data.listsFromZipOnly) {
                    ScriptText(if (data.lists.isEmpty()) t("此备份不含歌单。", "This archive contains no playlists.")
                        else t("仅恢复歌单、歌单收藏、排序及封面。", "Only playlists, stars, ordering and playlist covers will be restored."))
                } else if (!data.playlistOnly) {
                    SectionHeader(stringResource(R.string.backup_contents))
                    sections.forEachIndexed { i, label ->
                        if (flags[i]) ScriptText("• " + stringResource(label), Modifier.padding(vertical = 3.dp),
                            style = MaterialTheme.typography.body2)
                    }
                    if (data.options.config) ScriptText(stringResource(R.string.epsilon_archive_warning),
                        Modifier.padding(top = 8.dp), color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                    if (data.options.art || data.options.metadata || data.options.lyrics)
                        SwitchRow(stringResource(R.string.epsilon_archive_replace), null, replace, !busy,
                            "restore-replace") { replace = it }
                }
            }
            if (data.lists.isNotEmpty()) {
                item("playlists") {
                    FoldPill(stringResource(R.string.backup_playlists, data.lists.size), showPlaylists,
                        { showPlaylists = !showPlaylists }, Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                if (showPlaylists) itemsIndexed(data.lists, key = { index, list -> "playlist-$index-${list.id}" }) { i, list ->
                    ArchiveItem(i, data.lists.size, list.name,
                        pluralStringResource(R.plurals.track_count, list.members.size, list.members.size))
                }
            }
            if (skipped.isNotEmpty()) {
                item("skipped") {
                    FoldPill(stringResource(R.string.backup_skipped, skipped.size), showSkipped,
                        { showSkipped = !showSkipped }, Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                if (showSkipped) itemsIndexed(skipped, key = { _, row -> "skipped-${row.original.id}" }) { i, row ->
                    val picked = choices[row.original.id]
                    val detail = if (picked != null)
                        stringResource(R.string.backup_matched, compactDetails(picked.title, picked.artist, picked.folder))
                    else t("搜索本机曲库并手动匹配","Find a local track")
                    CandidateRow(i, skipped.size, row.original.trackLabel(),
                        Modifier.testTag("restore-manual-${row.original.id}"), subtitle = row.original.details(),
                        detail = detail, enabled = !busy) { active = row }
                }
            }
            if (review.isNotEmpty()) {
                item("review") {
                    SectionHeader(stringResource(R.string.backup_review, review.count { it.original.id in choices }, review.size))
                    ScriptText(stringResource(R.string.backup_choose_hint), color = supportingColor(),
                        style = MaterialTheme.typography.body2)
                }
                itemsIndexed(review, key = { _, row -> "review-${row.original.id}" }) { i, row ->
                    val original = row.original
                    val chosen = choices[original.id]
                    val state = if (chosen == null) stringResource(R.string.backup_candidates, row.candidates.size)
                        else stringResource(R.string.backup_matched, compactDetails(chosen.title, chosen.artist, chosen.folder))
                    CandidateRow(i, review.size, original.trackLabel(), Modifier.testTag("restore-review-${original.id}"),
                        subtitle = original.details(), detail = state, enabled = !busy) { active = row }
                }
            }
        }
    }
}

@Composable
private fun MatchSelection(match: SongMatch, initial: Track?, reserved: (String) -> Boolean,
    dismiss: () -> Unit, confirm: (Track?) -> Unit) {
    val t = labels()
    val original = match.original
    val archive = LocalContext.current.sempliceGraph.archive.library
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var candidates by remember(match) { mutableStateOf((listOfNotNull(initial) + match.candidates).distinctBy { it.id }) }
    var draft by remember(match) { mutableStateOf(initial) }
    LaunchedEffect(query) {
        failed = false
        if (query.isBlank()) {
            candidates = (listOfNotNull(initial) + match.candidates).distinctBy { it.id }
            searching = false
        } else {
            searching = true
            candidates = emptyList()
            delay(250)
            try { candidates = archive.findLocal(query) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { searching = false }
        }
    }
    DetailPanel(stringResource(R.string.backup_choose), dismiss, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillAction({ confirm(null) }, Modifier.weight(1f)) { ScriptText(stringResource(R.string.backup_skip)) }
            PrimaryAction(stringResource(R.string.done), draft != null, Modifier.weight(1f)) { confirm(draft) }
        }
    }) {
        CandidateList(candidates, key = { it.id }, header = {
            SectionHeader(original.trackLabel())
            ScriptText(original.details(), color = supportingColor(), style = MaterialTheme.typography.body2)
            OutlinedTextField(query, { query = it.take(200); draft = null },
                Modifier.fillMaxWidth().testTag("restore-search"), singleLine = true,
                label = { ScriptText(t("搜索本机曲库","Search this library")) })
            if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) ScriptText(stringResource(R.string.action_failed), color = MaterialTheme.colors.error)
            else if (!searching) SectionHeader(stringResource(R.string.backup_candidates, candidates.size))
            if (candidates.size == 100) ScriptText(t("已显示前 100 首，请缩小搜索范围。",
                "Showing 100 tracks. Refine your search to narrow the list."), style = MaterialTheme.typography.caption)
        }) { index, track ->
            val taken = reserved(track.id)
            val reason = if (taken) stringResource(R.string.backup_taken) else ""
            CandidateRow(index, candidates.size, track.title, Modifier.testTag("restore-match-${original.id}-${track.id}"),
                subtitle = track.artist, album = track.album,
                detail = compactDetails(durationLabel(track.durationMs), track.folder, reason),
                selected = draft?.id == track.id, enabled = !taken) { draft = track }
        }
    }
}

@Composable
private fun ArchiveItem(index: Int, count: Int, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CandidateNumber(index, count)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ScriptText(title, style = MaterialTheme.typography.subtitle1)
            if (detail.isNotBlank()) ScriptText(detail, style = MaterialTheme.typography.body2, color = supportingColor())
        }
    }
    Divider(color = MaterialTheme.colors.onSurface.copy(.10f))
}

@Composable
private fun SongIdentity.trackLabel() = tags.title.ifBlank { name.ifBlank { stringResource(R.string.unknown_title) } }
private fun SongIdentity.details() = compactDetails(tags.artist, tags.album, durationLabel(duration), name)
private fun durationLabel(duration: Long) = if (duration > 0) formatTime(duration) else ""
private fun compactDetails(vararg details: String) = details.filter { it.isNotBlank() }.joinToString(" · ")
