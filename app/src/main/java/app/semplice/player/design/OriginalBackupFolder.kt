package app.semplice.player.design

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun OriginalBackupFolder(enabled: Boolean = true, allowDisconnect: Boolean = false) {
    val backups = LocalContext.current.sempliceGraph.originalBackups
    val folder by backups.selected.collectAsStateWithLifecycle()
    val label = remember(folder) {
        folder?.let { runCatching { DocumentsContract.getTreeDocumentId(it).substringAfterLast('/').substringAfterLast(':') }.getOrNull() }
    }
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    fun select(tree: Uri?) {
        if (checking || !enabled) return
        scope.launch {
            checking = true
            problem = false
            try { backups.choose(tree) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem = true }
            finally { checking = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) select(tree)
    }
    Column {
        PillAction({
            try { picker.launch(folder) }
            catch (_: Exception) { problem = true }
        }, Modifier.testTag("original-backup-folder"), enabled = enabled && !checking) {
            Text(stringResource(R.string.original_backup_folder) + label?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty())
        }
        if (allowDisconnect && folder != null && !checking && enabled) {
            SmallAction({ select(null) }, Modifier.testTag("disconnect-backup-folder")) {
                Text(labels()("断开目录并保留备份", "Disconnect and keep backups"))
            }
        }
        Text(stringResource(if (problem) R.string.original_backup_failed else R.string.original_backup_hint),
            color = if (problem) MaterialTheme.colors.error else supportingColor(), style = MaterialTheme.typography.caption)
    }
}
