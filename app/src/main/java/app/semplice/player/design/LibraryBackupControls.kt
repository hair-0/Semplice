package app.semplice.player.design

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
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
    val playlists by model.playlists.collectAsStateWithLifecycle()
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
            if (choose) GlassAlert({ choose = false }, confirmButton = {
                PillAction({ choose = false }) { ScriptText(stringResource(R.string.cancel)) }
            }, text = {
                TrackedColumn(Modifier.heightIn(max = 420.dp)) {
                    items(playlists, key = { it.id }) { entry ->
                        PillAction({ selectedId = entry.id; choose = false }, Modifier.fillMaxWidth()) { ScriptText(entry.name) }
                    }
                }
            })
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

@Composable private fun LibraryImportPreview(data: RestorePreview, busy: Boolean, dismiss: () -> Unit,
    confirm: (Map<String,String>, Boolean) -> Unit) {
    val review = remember(data) { data.matches.filterNot { it.certain } }
    val claimed = remember(data) { data.matches.filter { it.certain }.mapNotNullTo(hashSetOf()) { it.candidates.singleOrNull()?.id } }
    val choices = remember(data) { mutableStateMapOf<String,String>() }
    var replace by remember(data) { mutableStateOf(false) }
    val count = data.matches.size - review.size + choices.size
    val flags = data.options.flags()
    GlassAlert({ if (!busy) dismiss() }, title = { ScriptText(stringResource(R.string.epsilon_archive_preview)) },
        text = {
            TrackedColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScriptText(stringResource(R.string.epsilon_archive_summary, count, data.matches.size, data.lists.size, data.conflicts))
                        ScriptText(stringResource(R.string.epsilon_archive_notice), style = MaterialTheme.typography.body2)
                        if (!data.playlistOnly) {
                            ScriptText(sections.filterIndexed { i, _ -> flags[i] }.map { stringResource(it) }.joinToString(" · "))
                            if (data.options.config) ScriptText(stringResource(R.string.epsilon_archive_warning), color = MaterialTheme.colors.error)
                            if (data.options.art || data.options.metadata || data.options.lyrics)
                                SwitchRow(stringResource(R.string.epsilon_archive_replace), null, replace, !busy,
                                    "restore-replace") { replace = it }
                        }
                    }
                }
                items(data.lists, key = { "list-${it.id}" }) { list ->
                    ScriptText("${list.name} · ${list.members.size}", Modifier.padding(vertical = 6.dp))
                }
                items(review, key = { "song-${it.original.id}" }) { row ->
                    val id = row.original.id
                    Column(Modifier.padding(vertical = 8.dp)) {
                        ScriptText(listOf(row.original.tags.title, row.original.tags.artist).filter { it.isNotBlank() }.joinToString(" · "))
                        if (row.candidates.isEmpty()) ScriptText(stringResource(R.string.epsilon_archive_unmatched),
                            style = MaterialTheme.typography.caption)
                        for (track in row.candidates) {
                            val checked = choices[id] == track.id
                            SwitchRow(track.title, listOf(track.artist, track.album, track.folder)
                                .filter { it.isNotBlank() }.joinToString(" · "), checked,
                                !busy && track.id !in claimed && (checked || track.id !in choices.values),
                                "restore-match-$id-${track.id}") { if (it) choices[id] = track.id else choices.remove(id) }
                        }
                    }
                }
            }
        }, confirmButton = {
            PrimaryAction(stringResource(R.string.epsilon_archive_import), !busy && (count > 0 || !data.playlistOnly),
                busy = busy) { confirm(choices.toMap(), replace) }
        }, dismissButton = {
            PillAction(dismiss, enabled = !busy) { ScriptText(stringResource(R.string.cancel)) }
        })
}
