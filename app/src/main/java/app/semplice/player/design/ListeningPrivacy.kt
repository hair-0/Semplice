package app.semplice.player.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.data.LocalInsights
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Keep deletion available even after the statistics plugin is removed or its access is withdrawn. */
@Composable
internal fun ListeningPrivacy(insights: LocalInsights, canRecord: Boolean) {
    val t = labels()
    val title = t("收听数据", "Listening data")
    var open by rememberSaveable { mutableStateOf(false) }
    SettingRow(title, t("管理本机分时记录", "Manage hourly totals on this device"),
        Glyph.Chart, "setting-listening-data") { open = true }
    if (!open) return

    val options by insights.options.collectAsStateWithLifecycle()
    val hasHours by insights.hasHours.collectAsStateWithLifecycle(initialValue = false)
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun update(block: suspend () -> Unit) {
        if (working) return
        working = true
        failed = false
        scope.launch {
            try { block(); deleting = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { working = false }
        }
    }
    fun back() {
        if (working) return
        if (deleting) deleting = false else open = false
        failed = false
    }
    val clear = t("关闭并清除分时统计", "Disable and clear hourly totals")
    GlassAlert(onDismissRequest = ::back, title = { ScriptText(if (deleting) clear else title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (deleting) {
                ScriptText(t("所有日期的分时数据都将删除。保留每日收听记录。",
                    "Delete hourly totals for all dates. Daily listening history will be kept."))
            } else {
                SwitchRow(t("分时统计", "Hourly totals"),
                    if (canRecord) t("只累计开启后的每小时收听时长。关闭后保留已有数据。",
                        "Count time by hour from now on. Switching this off keeps existing totals.")
                    else t("记录已暂停。请开启播放历史，并授权听歌统计插件读取统计。",
                        "Paused. Enable playback history and allow Listening Statistics to read statistics."),
                    options.hourly, !working && (canRecord || options.hourly), "setting-hourly") {
                    update { insights.hourly(it) }
                }
                if (hasHours || options.hourly) {
                    SmallAction({ deleting = true }, Modifier.testTag("clear-all-hours"), enabled = !working) {
                        ScriptText(clear, color = MaterialTheme.colors.error)
                    }
                }
            }
            if (failed) ScriptText(stringResource(R.string.action_failed), color = MaterialTheme.colors.error)
        }
    }, confirmButton = {
        if (deleting) {
            SmallAction({ update { insights.hourly(false, clear = true) } },
                Modifier.testTag("confirm-clear-hours"), enabled = !working) {
                ScriptText(t("清除", "Clear"), color = MaterialTheme.colors.error)
            }
        } else {
            SmallAction(::back, Modifier.testTag("listening-data-done"), enabled = !working) {
                ScriptText(stringResource(R.string.done))
            }
        }
    }, dismissButton = if (deleting) ({
        SmallAction(::back, Modifier.testTag("cancel-clear-hours"), enabled = !working) {
            ScriptText(stringResource(R.string.cancel))
        }
    }) else null)
}
