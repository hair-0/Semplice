package app.semplice.player.design

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.work.*
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.FontPrefetch
import kotlinx.coroutines.*
import java.io.File

@Composable internal fun BackupAndStorage(model: MainViewModel, bottom: Dp, backup: Boolean) {
    val context = LocalContext.current
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(model::exportConfig) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it?.toString() }
    if (pending != null) ConfirmDialog(stringResource(R.string.restore_config), stringResource(R.string.restore_body),
        { pending = null }, { pending?.let { model.restoreConfig(Uri.parse(it)) }; pending = null }, R.string.restore_config)
    var revision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val sizes by produceState(listOf(0L, 0L, 0L), revision, backup) {
        if (!backup) value = withContext(Dispatchers.IO) {
            fun size(file: File) = file.walkTopDown().filter(File::isFile).sumOf(File::length)
            val assets = size(File(context.filesDir, "typefaces")) + size(File(context.filesDir, "theme-backgrounds"))
            val cachedFonts = model.themeImages.unusedFontBytes()
            listOf(size(File(context.cacheDir, "youtube-audio")) + cachedFonts,
                (assets - cachedFonts).coerceAtLeast(0), size(context.filesDir) - assets + size(context.getDatabasePath("semplice.db").parentFile!!))
        }
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp)) {
        if (backup) {
            item { SettingRow(stringResource(R.string.export_config), stringResource(R.string.backup_hint), Glyph.ExportConfig, "backup-export") {
                save.launch("Semplice-" + java.time.LocalDate.now() + ".zip")
            } }
            item { SettingRow(stringResource(R.string.restore_config), null, Glyph.Restore, "backup-restore") {
                open.launch(arrayOf("application/zip", "application/octet-stream"))
            } }
        } else {
            items(3) { i ->
                val label = listOf(R.string.storage_cache, R.string.storage_assets, R.string.storage_protected)[i]
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    ScriptText(stringResource(label), Modifier.weight(1f))
                    ScriptText(android.text.format.Formatter.formatFileSize(context, sizes[i]), style = MaterialTheme.typography.caption)
                }
            }
            item { PillAction({ scope.launch {
                model.themeImages.cleanCatalogCache()
                model.clearAudioCache()
                revision++
            } }) { ScriptText(stringResource(R.string.clean_cache)) } }
            item { PillAction({ FontPrefetch.request(context) }) { ScriptText(stringResource(R.string.font_prefetch)) } }
            item { PillAction({ WorkManager.getInstance(context).cancelUniqueWork("offline-fonts-v1") }) { ScriptText(stringResource(R.string.stop_prefetch)) } }
        }
    }
}
