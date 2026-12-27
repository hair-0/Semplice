package app.semplice.player.design

import android.content.Context
import androidx.core.net.toUri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.*
import app.semplice.player.script.InstalledPlugin
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class FileSummary(val name: String, val folder: String, val format: String)
private data class ComparisonPage(val files: List<FileSummary>, val more: Boolean)

// Content provider paths stay on this screen. A provider may expose a folder name only.
private fun Track.localFolder(context: Context): String {
    val document = documentUri?.toUri()
    val source = uri.toUri()
    return runCatching {
        when {
            document?.authority == "com.android.externalstorage.documents" ->
                DocumentsContract.getDocumentId(document).substringBeforeLast('/', "")
            source.authority == MediaStore.AUTHORITY ->
                context.contentResolver.query(source, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            else -> null
        }
    }.getOrNull()?.trimEnd('/')?.takeIf { it.isNotBlank() }?.takeLast(300) ?: folder.takeLast(300)
}

private suspend fun HealthFile.describe(context: Context, model: MainViewModel): FileSummary {
    val file = model.fileTags.info(track)
    val format = listOfNotNull(
        file.format.takeIf { it.isNotBlank() }, quality.takeIf { it.isNotBlank() },
        track.durationMs.takeIf { it > 0 }?.let { formatTime(it) },
        file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
    ).joinToString(" · ")
    return FileSummary(file.name.take(260), track.localFolder(context), format)
}

@Composable
internal fun HealthComparisonDialog(
    model: MainViewModel, plugin: InstalledPlugin, request: HealthComparison, close: () -> Unit,
) {
    val context = LocalContext.current
    val health = context.sempliceGraph.health
    val t = labels()
    val scan by health.state.collectAsStateWithLifecycle(initialValue = null)
    val installed by model.scripts.store.installed.collectAsStateWithLifecycle()
    val authorized = installed.any { it.digest == plugin.digest && it.readyToRun &&
        "library" in it.permissions && "lyrics" in it.permissions }
    val current = scan?.token == request.token && scan?.status == "done" && authorized
    var offset by remember(request) { mutableIntStateOf(0) }
    val page by key(request, offset, current) {
        produceState<ComparisonPage?>(null) {
            if (current) value = try {
                withContext(Dispatchers.IO) {
                    health.compare(request, offset, plugin)?.let { results ->
                        ComparisonPage((listOf(results.anchor) + results.matches).map { it.describe(context, model) },
                            results.more)
                    }
                } ?: ComparisonPage(emptyList(), false)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ComparisonPage(emptyList(), false) }
        }
    }
    GlassAlert(close, modifier = Modifier.testTag("health-compare"),
        title = { ScriptText(if (request.category == "same") t("相同文件对照", "Identical files")
            else t("相似版本对照", "Similar editions")) },
        text = {
            val details = page
            when {
                !current || details?.files?.isEmpty() == true ->
                    ScriptText(t("曲库、权限或报告已变化，请返回重新检查。",
                        "Library, access or report changed. Go back and run a fresh scan."))
                details == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> key(offset) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ScriptText(t("根据上次检查配对，仅供核对。", "Based on the last scan. Read only."),
                            style = MaterialTheme.typography.body2, color = supportingColor())
                        details.files.forEachIndexed { index, file ->
                            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ScriptText(if (index == 0) t("所选文件", "Selected file")
                                    else t("对照文件 ", "Match ") + (offset + index),
                                    style = MaterialTheme.typography.caption, color = supportingColor())
                                ScriptText(file.name, style = MaterialTheme.typography.subtitle1)
                                if (file.folder.isNotBlank()) ScriptText(file.folder, style = MaterialTheme.typography.body2)
                                ScriptText(file.format, style = MaterialTheme.typography.body2, color = supportingColor())
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { PillAction(close) { ScriptText(stringResource(R.string.done)) } },
        dismissButton = {
            if (current && offset > 0) SmallAction({ offset -= HEALTH_COMPARISON_PAGE }) {
                ScriptText(t("上一页", "Previous"))
            }
            if (current && page?.more == true) SmallAction({ offset += HEALTH_COMPARISON_PAGE }) {
                ScriptText(t("下一页", "Next"))
            }
        })
}
