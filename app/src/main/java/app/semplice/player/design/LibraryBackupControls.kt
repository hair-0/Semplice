package app.semplice.player.design

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Divider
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
import java.time.LocalDate
import kotlinx.coroutines.*

private val sections = listOf(R.string.epsilon_archive_config, R.string.epsilon_archive_lists,
    R.string.epsilon_archive_meta, R.string.epsilon_archive_lyrics, R.string.epsilon_archive_art,
    R.string.epsilon_archive_history, R.string.epsilon_archive_ai)
private fun BackupOptions.flags() = booleanArrayOf(config, playlists, metadata, lyrics, art, history, ai)

@Composable internal fun LibraryBackupControls(model: MainViewModel) {
    val context = LocalContext.current
    val archive = context.sempliceGraph.archive.library
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var flags by rememberSaveable { mutableStateOf(BackupOptions().flags()) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val entries by model.playlists.collectAsStateWithLifecycle()
    val playlists = remember(entries) { entries.distinctBy { it.id } }
    val selected = playlists.find { it.id == selectedId }
    fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) work {
            archive.export(uri, BackupOptions(flags[0], flags[1], flags[2], flags[3], flags[4], flags[5], flags[6]))
            model.showMessage(R.string.backup_ok)
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) work { preview = archive.inspect(uri) }
    }
    val playlist = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) work {
            val name = withContext(Dispatchers.IO) {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
            preview = archive.inspect(uri, name?.substringBeforeLast('.') ?: "M3U")
        }
    }
    val saveList = rememberLauncherForActivityResult(CreateDocument("audio/x-mpegurl")) { uri ->
        if (uri != null) work {
            archive.exportPlaylist(uri, requireNotNull(selectedId))
            model.showMessage(R.string.backup_ok)
        }
    }
    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FoldPill(stringResource(R.string.epsilon_library_backup), section == 1,
            { if (!busy) section = if (section == 1) 0 else 1 }, Modifier.fillMaxWidth())
        if (section == 1) {
            ScriptText(stringResource(R.string.epsilon_library_transfer), style = MaterialTheme.typography.body2)
            sections.forEachIndexed { i, title ->
                SwitchRow(stringResource(title), null, flags[i], !busy, "backup-option-$i") { value ->
                    flags = flags.copyOf().also { it[i] = value }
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
    preview?.let { data ->
        DisposableEffect(data) { onDispose { if (!busy) data.discard() } }
        LibraryImportPreview(data, busy, { preview = null }) { choices, replace ->
            work {
                try { archive.restore(data, choices, replace); model.showMessage(R.string.epsilon_archive_ok) }
                finally { data.discard(); preview = null }
            }
        }
    }
}

@Composable
private fun LibraryImportPreview(data: RestorePreview, busy: Boolean, dismiss: () -> Unit,
    confirm: (Map<String, String>, Boolean) -> Unit) {
    val (review, skipped) = remember(data) {
        data.matches.filterNot { it.certain }.partition { it.candidates.isNotEmpty() }
    }
    val claimed = remember(data) {
        data.matches.asSequence().filter { it.certain }.mapNotNullTo(hashSetOf()) { it.candidates.singleOrNull()?.id }
    }
    val choices = remember(data) { mutableStateMapOf<String, String>() }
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
        val reserved = remember(editing) { choices.filterKeys { it != id }.values.toHashSet() }
        MatchSelection(editing, choices[id], { it in claimed || it in reserved }, { active = null }) { chosen ->
            if (chosen == null) choices.remove(id) else choices[id] = chosen
            active = null
        }
        return
    }
    DetailPanel(stringResource(R.string.epsilon_archive_preview), { if (!busy) dismiss() },
        modifier = Modifier.testTag("restore-preview"), footer = {
            PrimaryAction(stringResource(R.string.epsilon_archive_import), !busy && (count > 0 || !data.playlistOnly),
                busy = busy) { confirm(choices.toMap(), replace) }
        }) {
        TrackedColumn(Modifier.fillMaxWidth(), state = scroll) {
            item("summary") {
                SectionHeader(stringResource(R.string.epsilon_archive_summary, count, data.matches.size, data.lists.size, data.conflicts))
                ScriptText(stringResource(R.string.epsilon_archive_notice), style = MaterialTheme.typography.body2,
                    color = supportingColor())
                if (!data.playlistOnly) {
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
                    ArchiveItem(i, skipped.size, row.original.trackLabel(), row.original.details())
                }
            }
            if (review.isNotEmpty()) {
                item("review") {
                    SectionHeader(stringResource(R.string.backup_review, choices.size, review.size))
                    ScriptText(stringResource(R.string.backup_choose_hint), color = supportingColor(),
                        style = MaterialTheme.typography.body2)
                }
                itemsIndexed(review, key = { _, row -> "review-${row.original.id}" }) { i, row ->
                    val original = row.original
                    val chosen = row.candidates.find { it.id == choices[original.id] }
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
private fun MatchSelection(match: SongMatch, initial: String?, reserved: (String) -> Boolean,
    dismiss: () -> Unit, confirm: (String?) -> Unit) {
    val original = match.original
    val candidates = remember(match) { match.candidates.distinctBy { it.id } }
    var draft by remember(match) { mutableStateOf(initial) }
    DetailPanel(stringResource(R.string.backup_choose), dismiss, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillAction({ confirm(null) }, Modifier.weight(1f)) { ScriptText(stringResource(R.string.backup_skip)) }
            PrimaryAction(stringResource(R.string.done), draft != null, Modifier.weight(1f)) { confirm(draft) }
        }
    }) {
        CandidateList(candidates, key = { it.id }, header = {
            SectionHeader(original.trackLabel())
            ScriptText(original.details(), color = supportingColor(), style = MaterialTheme.typography.body2)
            SectionHeader(stringResource(R.string.backup_candidates, candidates.size))
        }) { index, track ->
            val taken = reserved(track.id)
            val reason = if (taken) stringResource(R.string.backup_taken) else ""
            CandidateRow(index, candidates.size, track.title, Modifier.testTag("restore-match-${original.id}-${track.id}"),
                subtitle = track.artist, album = track.album,
                detail = compactDetails(durationLabel(track.durationMs), track.folder, reason),
                selected = draft == track.id, enabled = !taken) { draft = track.id }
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
