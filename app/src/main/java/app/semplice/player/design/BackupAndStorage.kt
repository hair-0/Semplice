package app.semplice.player.design

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import java.io.File

@Composable internal fun BackupAndStorage(model: MainViewModel, bottom: Dp, backup: Boolean) {
    val context = LocalContext.current
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val t = labels()
    var pluginPreferences by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) model.exportConfig(uri, pluginPreferences)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it?.toString() }
    if (pending != null) ConfirmDialog(stringResource(R.string.restore_config), stringResource(R.string.restore_body),
        { pending = null }, { pending?.let { model.restoreConfig(Uri.parse(it), pluginPreferences) }; pending = null }, R.string.restore_config)
    var revision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scheduler by produceState<WorkManager?>(null, context, backup) {
        value = null
        if (!backup) try {
            value = withContext(Dispatchers.IO) { WorkManager.getInstance(context.applicationContext) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { model.showMessage(R.string.action_failed) }
    }
    val jobs by remember(scheduler, backup) {
        val manager = scheduler
        if (backup || manager == null) flowOf(emptyList<WorkInfo>())
        else manager.getWorkInfosForUniqueWorkFlow(FontPrefetch.WORK_NAME)
            .catch { model.showMessage(R.string.action_failed) }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val running = jobs.firstOrNull { !it.state.isFinished }
    val progress = running?.progress ?: jobs.firstOrNull()?.outputData
    var cleaning by remember { mutableStateOf(false) }
    val sizes by produceState(listOf(0L, 0L, 0L), revision, backup, running?.state) {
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
            item {
                SwitchRow(t("配置备份包含内置插件偏好", "Include built-in plugin preferences"),
                    t("导出和恢复时包含置顶、常用模式、批量步骤和封面显示。始终排除插件代码、权限、私有地址和任务。",
                        "Export and restore pins, modes, batch steps and cover display. Excludes code, permissions, private URLs and jobs."),
                    pluginPreferences, true, "backup-plugin-settings") { pluginPreferences = it }
            }
            item { SettingRow(stringResource(R.string.export_config), stringResource(R.string.backup_hint), Glyph.ExportConfig, "backup-export") {
                save.launch("Semplice-" + java.time.LocalDate.now() + ".zip")
            } }
            item { SettingRow(stringResource(R.string.restore_config), null, Glyph.Restore, "backup-restore") {
                open.launch(arrayOf("application/zip", "application/octet-stream"))
            } }
            item { LibraryBackupControls(model) }
        } else {
            items(3) { i ->
                val label = listOf(R.string.storage_cache, R.string.storage_assets, R.string.storage_protected)[i]
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    ScriptText(stringResource(label), Modifier.weight(1f))
                    ScriptText(android.text.format.Formatter.formatFileSize(context, sizes[i]), style = MaterialTheme.typography.caption)
                }
            }
            item {
                PrimaryAction(stringResource(R.string.clean_cache), !cleaning, Modifier.padding(vertical = 10.dp), busy = cleaning) {
                    cleaning = true
                    scope.launch {
                        try {
                            model.scripts.trimMemory()
                            model.themeImages.cleanCatalogCache()
                            model.clearAudioCache()
                            revision++
                            model.showMessage(R.string.delta_cleared)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { model.showMessage(R.string.action_failed) }
                        finally { cleaning = false }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 16.dp)) {
                    ScriptText(stringResource(R.string.delta_prefetch), style = MaterialTheme.typography.subtitle1)
                    val total = progress?.getInt("total", 0) ?: 0
                    val done = progress?.getInt("done", 0) ?: 0
                    if (running != null) {
                        if (total > 0) {
                            LinearProgressIndicator(done.toFloat() / total, Modifier.fillMaxWidth())
                            ScriptText(stringResource(R.string.delta_font_progress, done, total))
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (jobs.firstOrNull()?.state == WorkInfo.State.FAILED) {
                        ScriptText(stringResource(R.string.action_failed), color = MaterialTheme.colors.error)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PillAction({ scheduler?.let(FontPrefetch::request) }, Modifier.weight(1f), enabled = scheduler != null && running == null) {
                            ScriptText(stringResource(R.string.font_prefetch))
                        }
                        PillAction({ scheduler?.cancelUniqueWork(FontPrefetch.WORK_NAME) }, Modifier.weight(1f), enabled = scheduler != null && running != null) {
                            ScriptText(stringResource(R.string.stop_prefetch))
                        }
                    }
                }
            }
        }
    }
}
