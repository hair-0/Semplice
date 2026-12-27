@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.semplice.player.design

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.ScanExclusion
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.*
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FolderSettings(model: MainViewModel, bottom: Dp, onPermissions: () -> Unit) {
    val folders by model.library.folders.collectAsStateWithLifecycle(emptyList())
    val counts by model.library.folderCounts.collectAsStateWithLifecycle(emptyMap())
    val removedCount by model.library.removedCount.collectAsStateWithLifecycle(0)
    val exclusions by model.library.exclusions.collectAsStateWithLifecycle(emptyList())
    val permission by model.library.hasPermission.collectAsStateWithLifecycle()
    val reports by model.library.folderReports.collectAsStateWithLifecycle()
    val restore by model.fileRestoration.collectAsStateWithLifecycle()
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var showRules by remember { mutableStateOf(false) }
    var showRemoved by remember { mutableStateOf(false) }
    var showGrants by remember { mutableStateOf(false) }
    var browseFolder by remember { mutableStateOf<MusicFolder?>(null) }
    var browseSong by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val rows = if (showRemoved && removedCount > 0) {
        val matches by remember(model, query) { model.library.removedSongs(query) }
            .collectAsStateWithLifecycle(emptyList())
        matches
    } else emptyList()
    val selectedIds = remember(rows, selected) { rows.mapNotNullTo(mutableSetOf()) { it.id.takeIf(selected::contains) } }
    val renewAudio = rememberAudioRegrant(model)
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) model.importAudio(it)
    }
    val exclude = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addScanExclusion(it)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val original = expected
        expected = null
        if (uri != null) model.addMusicFolder(uri, original)
    }
    fun pickFolder(original: String?) {
        expected = original
        runCatching { picker.launch(original?.let(Uri::parse)) }.onFailure {
            expected = null
            model.showMessage(R.string.files_unavailable)
        }
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        modifier = Modifier.fillMaxWidth().testTag("folder-management")) {
        item("actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillAction({ pickFolder(null) }, Modifier.testTag("add-music-folder")) {
                    Text(stringResource(R.string.folder_add))
                }
                PillAction({
                    runCatching { audio.launch(arrayOf("audio/*", "application/ogg")) }
                        .onFailure { model.showMessage(R.string.files_unavailable) }
                }, Modifier.testTag("manual-add-files")) { Text(stringResource(R.string.manual_add_files)) }
            }
        }
        item("folders") {
            SectionTitle(stringResource(R.string.files_added, folders.size))
            if (folders.isEmpty()) Hint(stringResource(R.string.folder_empty_hint))
        }
        items(folders, key = { "folder-" + it.uri }) { folder ->
            val id = folder.uri
            val busy = reports[id]?.phase == FolderScanPhase.SCANNING
            MusicSourceRow(folder, counts[id] ?: 0, reports[id], expanded == id,
                toggle = { expanded = if (expanded == id) null else id },
                scan = { if (busy) model.cancelFolderScan(id) else model.rescanFolder(id) },
                browse = { browseFolder = folder }, renew = { pickFolder(id) }, remove = { removing = id })
        }
        item("scan") {
            SectionTitle(stringResource(R.string.files_scan))
            FoldRow(stringResource(R.string.files_rule_count, exclusions.count { it.enabled }),
                showRules, "folder-exclusions") { showRules = !showRules }
        }
        if (showRules) {
            item("presets") {
                Hint(stringResource(R.string.scan_exclusions_hint))
                Subheading(stringResource(R.string.files_defaults))
            }
            items(exclusions.filter { it.key.startsWith("preset:") }, key = { it.key }) { rule ->
                ExclusionRow(model, rule)
            }
            item("custom") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Subheading(stringResource(R.string.files_custom)) }
                    SmallAction({
                        runCatching { exclude.launch(null) }.onFailure { model.showMessage(R.string.files_unavailable) }
                    }) { Text(stringResource(R.string.scan_exclusion_add)) }
                }
            }
            items(exclusions.filterNot { it.key.startsWith("preset:") }, key = { "exclude-" + it.key }) {
                ExclusionRow(model, it)
            }
        }
        item("removed") {
            Hairline()
            FoldRow(stringResource(R.string.files_removed_count, removedCount), showRemoved, "folder-removed") {
                showRemoved = !showRemoved
                query = ""
                selected = emptySet()
            }
        }
        if (showRemoved) {
            item("restore-controls") {
                if (removedCount == 0) Hint(stringResource(R.string.files_none_removed))
                else {
                    Hint(stringResource(R.string.files_removed_hint))
                    OutlinedTextField(query, { query = it; selected = emptySet() },
                        Modifier.fillMaxWidth().testTag("removed-query"), singleLine = true,
                        visualTransformation = scriptInput(),
                        placeholder = { Text(stringResource(R.string.files_find_removed)) },
                        leadingIcon = { GlyphIcon(Glyph.Search, size = 20.dp) },
                        trailingIcon = if (query.isEmpty()) null else ({
                            GlyphButton(Glyph.Close, stringResource(R.string.cancel), { query = ""; selected = emptySet() })
                        }))
                    if (rows.isNotEmpty()) {
                        val all = selectedIds.size == rows.size
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallAction(onClick = {
                                selected = if (all) emptySet() else rows.mapTo(mutableSetOf()) { it.id }
                            }, enabled = !restore.busy, modifier = Modifier.testTag("removed-select-all")) {
                                Text(stringResource(if (all) R.string.files_none else R.string.files_all))
                            }
                            if (selectedIds.isNotEmpty()) PillAction({
                                model.restoreRemoved(selectedIds)
                                selected = emptySet()
                            }, Modifier.testTag("removed-restore-batch"), enabled = !restore.busy) {
                                Text(stringResource(R.string.files_restore_selected, selectedIds.size))
                            }
                        }
                    } else if (query.isNotEmpty()) Hint(stringResource(R.string.files_no_match))
                }
                if (restore.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Hint(stringResource(R.string.files_restore_busy))
                }
            }
            items(rows, key = { "hidden-" + it.id }) { song ->
                val problem = restore.failures[song.id]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 58.dp)
                        .toggleable(song.id in selectedIds, enabled = !restore.busy, role = Role.Checkbox) { checked ->
                            selected = if (checked) selected + song.id else selected - song.id
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(song.id in selectedIds, null, Modifier.padding(end = 12.dp))
                        Column {
                            Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val detail = listOf(song.artist, song.folder).filter(String::isNotBlank).joinToString(" · ")
                            if (detail.isNotEmpty()) Text(detail, color = supportingColor(), style = MaterialTheme.typography.caption,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    SmallAction({ model.restoreRemoved(setOf(song.id)) }, enabled = !restore.busy,
                        modifier = Modifier.testTag("restore-" + song.id)) { Text(stringResource(R.string.restore_track)) }
                }
                if (problem != null) {
                    Hint(stringResource(problem.message))
                    FlowRow {
                        SmallAction({ browseSong = song.id }) { Text(stringResource(R.string.open_folder)) }
                        if (problem != SourceProblem.EXCLUDED) SmallAction({ renewAudio(song.id, null) }) {
                            Text(stringResource(R.string.files_regrant_audio))
                        }
                    }
                }
                Hairline()
            }
        }
        item("storage") {
            SectionTitle(stringResource(R.string.files_storage))
            Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClick = onPermissions)
                .testTag("folders-audio-permission").padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.settings_audio_permission))
                    Hint(stringResource(if (permission) R.string.audio_permission_granted else R.string.audio_permission_optional))
                }
                GlyphIcon(Glyph.Forward, size = 18.dp)
            }
            Hairline()
            val granted = folders.count { it.hasAccess }
            FoldRow(stringResource(R.string.files_grants), showGrants, "folder-grants",
                stringResource(R.string.files_grants_summary, granted, folders.size - granted)) { showGrants = !showGrants }
            if (showGrants && folders.isEmpty()) Hint(stringResource(R.string.folder_empty))
        }
        if (showGrants) items(folders.sortedBy { it.hasAccess }, key = { "grant-" + it.uri }) { folder ->
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Hint(stringResource(if (folder.hasAccess) R.string.files_authorized else R.string.files_unauthorized))
                }
                SmallAction({ pickFolder(folder.uri) }, enabled = reports[folder.uri]?.phase != FolderScanPhase.SCANNING) {
                    Text(stringResource(R.string.folder_reauthorize))
                }
            }
        }
    }
    removing?.let { uri ->
        ConfirmDialog(stringResource(R.string.folder_remove), stringResource(R.string.folder_remove_hint),
            { removing = null }, { removing = null; model.removeMusicFolder(uri) })
    }
    browseFolder?.let { folder ->
        BrowseLocation(model, folder = folder, reauthorizeFolder = { pickFolder(folder.uri) }) { browseFolder = null }
    }
    browseSong?.let { id -> BrowseLocation(model, songId = id) { browseSong = null } }
}

@Composable
private fun MusicSourceRow(folder: MusicFolder, count: Int, report: FolderScanReport?, open: Boolean,
    toggle: () -> Unit, scan: () -> Unit, browse: () -> Unit, renew: () -> Unit, remove: () -> Unit) {
    val busy = report?.phase == FolderScanPhase.SCANNING
    val access = folder.hasAccess && report?.phase != FolderScanPhase.ACCESS_LOST
    val whenScanned = if (folder.lastScan == 0L) stringResource(R.string.files_no_scan)
        else stringResource(R.string.files_last_scan,
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(folder.lastScan)))
    val state = stringResource(if (access) R.string.files_authorized else R.string.files_unauthorized)
    FoldRow(folder.name, open, "folder-" + folder.uri,
        listOf(pluralStringResource(R.plurals.track_count, count, count), state, whenScanned).joinToString(" · "), toggle)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (report != null && (access || report.phase == FolderScanPhase.ACCESS_LOST)) {
        val status = when (report.phase) {
            FolderScanPhase.COMPLETE, FolderScanPhase.PARTIAL ->
                stringResource(R.string.folder_scan_summary, report.added, report.skipped, report.failed)
            FolderScanPhase.EMPTY -> stringResource(R.string.folder_scan_done)
            FolderScanPhase.CANCELLED -> stringResource(R.string.folder_scan_cancelled)
            FolderScanPhase.FAILED -> stringResource(R.string.folder_import_failed)
            FolderScanPhase.ACCESS_LOST -> stringResource(R.string.folder_reauthorization_needed)
            FolderScanPhase.SCANNING -> stringResource(R.string.files_scanning)
        }
        Hint(status, Modifier.testTag("folder-scan-report"))
    }
    if (open || busy) FlowRow {
        if (access || busy) SmallAction(scan) {
            Text(stringResource(if (busy) R.string.cancel else R.string.folder_rescan))
        }
        if (open && !busy) {
            SmallAction(browse) { Text(stringResource(R.string.files_browse)) }
            SmallAction(renew) { Text(stringResource(R.string.folder_reauthorize)) }
            SmallAction(remove) { Text(stringResource(R.string.remove), color = MaterialTheme.colors.error) }
        }
    }
    Hairline()
}

@Composable
private fun ExclusionRow(model: MainViewModel, rule: ScanExclusion) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(rule.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!rule.key.startsWith("preset:")) SmallAction({ model.removeScanExclusion(rule) }) {
            Text(stringResource(R.string.remove))
        }
        val accent = LocalDecorativeAccent.current
        Switch(rule.enabled, { model.setScanExclusion(rule, it) },
            colors = SwitchDefaults.colors(checkedThumbColor = accent, checkedTrackColor = accent))
    }
}

@Composable
private fun FoldRow(label: String, open: Boolean, tag: String, detail: String? = null, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (detail == null) 56.dp else 68.dp)
        .clickable(role = Role.Button, onClick = toggle).testTag(tag).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.body1)
            if (detail != null) Hint(detail)
        }
        GlyphIcon(if (open) Glyph.Up else Glyph.Down,
            stringResource(if (open) R.string.collapse_section else R.string.expand_section), size = 18.dp)
    }
}

@Composable private fun SectionTitle(label: String) = Text(label, Modifier.padding(top = 20.dp, bottom = 4.dp),
    color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2)

@Composable private fun Subheading(label: String) = Text(label, Modifier.padding(top = 10.dp, bottom = 6.dp),
    color = supportingColor(), style = MaterialTheme.typography.caption)

@Composable private fun Hint(label: String, modifier: Modifier = Modifier) =
    Text(label, modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.body2, color = supportingColor())

@Composable private fun Hairline() = Divider(color = MaterialTheme.colors.onSurface.copy(alpha = .09f))
