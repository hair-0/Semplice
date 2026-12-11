package app.semplice.player.design

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.material.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.FolderScanPhase

@Composable
internal fun FolderSettings(model: MainViewModel, bottom: Dp) {
    val folders by model.library.folders.collectAsStateWithLifecycle(emptyList())
    val hidden by model.library.hiddenSongs.collectAsStateWithLifecycle(emptyList())
    val exclusions by model.library.exclusions.collectAsStateWithLifecycle(emptyList())
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) model.importAudio(it)
    }
    val exclude = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addScanExclusion(it)
    }
    val reports by model.library.folderReports.collectAsStateWithLifecycle()
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val original = expected
        expected = null
        if (uri != null) model.addMusicFolder(uri, original)
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        modifier = Modifier.fillMaxWidth().testTag("folder-management")) {
        item {
            TextButton(onClick = { audio.launch(arrayOf("audio/*", "application/ogg")) },
                modifier = Modifier.testTag("manual-add-files")) { Text(stringResource(R.string.manual_add_files)) }
            TextButton(onClick = {
                expected = null
                runCatching { picker.launch(null) }.onFailure { model.showMessage(R.string.folder_import_failed) }
            }, modifier = Modifier.testTag("add-music-folder")) {
                Text(stringResource(R.string.folder_add))
            }
        }
        if (hidden.isNotEmpty()) item { AppearanceHeading(stringResource(R.string.hidden_songs)) }
        items(hidden, key = { "hidden-" + it.id }) { song ->
            SettingRow(song.title, stringResource(R.string.restore_track), Glyph.Reload, "restore-" + song.id) { model.restoreHidden(song) }
        }
        if (folders.isEmpty()) item {
            EmptyScene(Glyph.Import, stringResource(R.string.folder_empty), stringResource(R.string.folder_empty_hint))
        }
        items(folders, key = { it.uri }) { folder ->
            val status = reports[folder.uri]
            val busy = status?.phase == FolderScanPhase.SCANNING
            Column(Modifier.padding(vertical = 9.dp)) {
                Text(folder.name, style = MaterialTheme.typography.subtitle1)
                if (!folder.hasAccess) Text(stringResource(R.string.folder_reauthorization_needed),
                    style = MaterialTheme.typography.body2, color = supportingColor())
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                if (folder.hasAccess && status != null && !busy) {
                    Text(when (status.phase) {
                        FolderScanPhase.COMPLETE, FolderScanPhase.PARTIAL ->
                            stringResource(R.string.folder_scan_summary, status.added, status.skipped, status.failed)
                        FolderScanPhase.EMPTY -> stringResource(R.string.folder_scan_done)
                        FolderScanPhase.CANCELLED -> stringResource(R.string.folder_scan_cancelled)
                        FolderScanPhase.FAILED -> stringResource(R.string.folder_import_failed)
                        FolderScanPhase.ACCESS_LOST -> stringResource(R.string.folder_reauthorization_needed)
                        FolderScanPhase.SCANNING -> ""
                    }, style = MaterialTheme.typography.body2, color = supportingColor(),
                        modifier = Modifier.testTag("folder-scan-report"))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !busy, onClick = {
                        if (folder.hasAccess) model.rescanFolder(folder.uri)
                        else {
                            expected = folder.uri
                            runCatching { picker.launch(Uri.parse(folder.uri)) }
                                .onFailure { model.showMessage(R.string.folder_import_failed) }
                        }
                    }) { Text(stringResource(if (folder.hasAccess) R.string.folder_rescan else R.string.folder_reauthorize)) }
                    TextButton(onClick = {
                        if (busy) model.cancelFolderScan(folder.uri) else removing = folder.uri
                    }) { Text(stringResource(if (busy) R.string.cancel else R.string.remove)) }
                }
                Divider()
            }
        }
        item {
            Text(stringResource(R.string.scan_exclusions), style = MaterialTheme.typography.h6, modifier = Modifier.padding(top = 18.dp))
            Text(stringResource(R.string.scan_exclusions_hint), style = MaterialTheme.typography.body2, color = supportingColor())
            TextButton(onClick = { exclude.launch(null) }) { Text(stringResource(R.string.scan_exclusion_add)) }
        }
        items(exclusions, key = { it.key }) { rule ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(rule.label, modifier = Modifier.weight(1f))
                if (!rule.key.startsWith("preset:")) TextButton(onClick = { model.removeScanExclusion(rule) }) {
                    Text(stringResource(R.string.remove))
                }
                Switch(rule.enabled, { model.setScanExclusion(rule, it) })
            }
        }
    }
    removing?.let { uri ->
        GlassAlert(onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.folder_remove)) },
            text = { Text(stringResource(R.string.folder_remove_hint)) },
            confirmButton = { TextButton(onClick = { removing = null; model.removeMusicFolder(uri) }) {
                Text(stringResource(R.string.remove))
            } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
