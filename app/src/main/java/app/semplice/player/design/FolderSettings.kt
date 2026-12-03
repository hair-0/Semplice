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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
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

@Composable
internal fun FolderSettings(model: MainViewModel, bottom: Dp) {
    val folders by model.library.folders.collectAsStateWithLifecycle(emptyList())
    val scanning by model.library.scanningFolders.collectAsStateWithLifecycle()
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val original = expected
        expected = null
        if (uri != null) model.addMusicFolder(uri, original)
    }
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        modifier = Modifier.fillMaxWidth().testTag("folder-management")) {
        item {
            TextButton(onClick = {
                expected = null
                runCatching { picker.launch(null) }.onFailure { model.showMessage(R.string.folder_import_failed) }
            }, modifier = Modifier.testTag("add-music-folder")) {
                Text(stringResource(R.string.folder_add))
            }
        }
        if (folders.isEmpty()) item {
            EmptyScene(Glyph.Import, stringResource(R.string.folder_empty), stringResource(R.string.folder_empty_hint))
        }
        items(folders, key = { it.uri }) { folder ->
            val busy = folder.uri in scanning
            Column(Modifier.padding(vertical = 9.dp)) {
                Text(folder.name, style = MaterialTheme.typography.subtitle1)
                if (!folder.hasAccess) Text(stringResource(R.string.folder_reauthorization_needed),
                    style = MaterialTheme.typography.body2, color = supportingColor())
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !busy, onClick = {
                        if (folder.hasAccess) model.rescanFolder(folder.uri)
                        else {
                            expected = folder.uri
                            runCatching { picker.launch(Uri.parse(folder.uri)) }
                                .onFailure { model.showMessage(R.string.folder_import_failed) }
                        }
                    }) { Text(stringResource(if (folder.hasAccess) R.string.folder_rescan else R.string.folder_reauthorize)) }
                    TextButton(enabled = !busy, onClick = { removing = folder.uri }) { Text(stringResource(R.string.remove)) }
                }
                Divider()
            }
        }
    }
    removing?.let { uri ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.folder_remove)) },
            text = { Text(stringResource(R.string.folder_remove_hint)) },
            confirmButton = { TextButton(onClick = { removing = null; model.removeMusicFolder(uri) }) {
                Text(stringResource(R.string.remove))
            } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
