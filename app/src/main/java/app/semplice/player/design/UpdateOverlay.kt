package app.semplice.player.design

import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import app.semplice.player.R
import app.semplice.player.updates.*

@Composable
internal fun DownloadProgress(current: UpdateState.Downloading, modifier: Modifier = Modifier, paused: Boolean = false) {
    val context = LocalContext.current
    val t = labels()
    val progress = (current.received.toDouble() / current.offer.size.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
    if (current.received >= current.offer.size) {
        if (paused) LinearProgressIndicator(1f, modifier.fillMaxWidth()) else LinearProgressIndicator(modifier.fillMaxWidth())
        ScriptText(if (paused) t("下载完成，继续以校验安装包","Downloaded. Resume to verify the APK.")
            else t("正在校验安装包…","Verifying APK…"), style = MaterialTheme.typography.body2)
    } else {
        LinearProgressIndicator(progress, modifier.fillMaxWidth())
        ScriptText("${(100 * progress).toInt().coerceAtMost(99)}%    " +
            Formatter.formatFileSize(context, current.received) + " / " +
            Formatter.formatFileSize(context, current.offer.size), style = MaterialTheme.typography.body2)
        if (!paused) current.estimate?.let { DownloadEstimate(it) }
    }
}

@Composable
private fun DownloadEstimate(estimate: TransferEstimate) {
    var visible by remember(estimate) { mutableStateOf(estimate.visibleFor(SystemClock.elapsedRealtime()) > 0) }
    LaunchedEffect(estimate) {
        kotlinx.coroutines.delay(estimate.visibleFor(SystemClock.elapsedRealtime()))
        visible = false
    }
    if (!visible) return
    val t = labels()
    val speed = Formatter.formatShortFileSize(LocalContext.current, estimate.bytesPerSecond)
    val remaining = if (estimate.secondsLeft in 1..86_399) {
        val duration = DateUtils.formatElapsedTime(estimate.secondsLeft)
        t("  ·  预计剩余 $duration", "  ·  ~$duration left")
    } else ""
    ScriptText("$speed/s$remaining", Modifier.testTag("update-transfer-estimate"),
        style = MaterialTheme.typography.caption)
}

@Composable
internal fun BoxScope.UpdateOverlay(
    updates: AppUpdateCoordinator,
    bottom: Dp,
    onDetailsPage: Boolean,
    blocked: Boolean,
    openDetails: () -> Unit,
) {
    val state by updates.state.collectAsStateWithLifecycle()
    val prompt by updates.prompt.collectAsStateWithLifecycle()
    val t = labels()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focused = LocalWindowInfo.current.isWindowFocused
    var dialog by rememberSaveable(prompt?.version?.toString()) { mutableStateOf(false) }
    LaunchedEffect(prompt, blocked, focused, lifecycle, onDetailsPage) {
        if (prompt == null) return@LaunchedEffect
        if (onDetailsPage) updates.dismissPrompt()
        else if (!blocked && focused) lifecycle.withResumed { dialog = true }
    }
    if (blocked || onDetailsPage) return
    val offer = prompt
    if (offer != null && dialog && state is UpdateState.Available) {
        val remind = { updates.dismissPrompt(later = true) }
        GlassAlert(remind, modifier = Modifier.testTag("startup-update"),
            title = { ScriptText(t("发现新版本", "Update available")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    UpdatePackage(offer.version.toString(), offer.size)
                    if (offer.notes.isNotBlank()) {
                        ScriptText(stringResource(R.string.update_notes), style = MaterialTheme.typography.subtitle1)
                        ScriptText(offer.notes, style = MaterialTheme.typography.body2)
                    }
                }
            }, dismissButton = {
                SmallAction(remind, Modifier.testTag("update-remind")) { ScriptText(t("稍后提醒","Remind me later")) }
                PillAction({ updates.dismissPrompt(); openDetails() }, Modifier.testTag("update-details")) {
                    ScriptText(t("查看详情","Details"))
                }
            }, confirmButton = {
                PillAction(updates::download, Modifier.testTag("update-now"), primary = true) {
                    ScriptText(t("立即更新","Update now"))
                }
            })
        return
    }

    val current = state
    val version = when (current) {
        is UpdateState.Downloading -> current.offer.version.toString()
        is UpdateState.Ready -> current.update.versionName
        is UpdateState.Installing -> current.update.versionName
        is UpdateState.Available -> if (current.partial > 0 || current.issue != null && current.issue != UpdateIssue.DOWNLOAD_CANCELED)
            current.offer.version.toString() else return
        else -> return
    }
    val downloading = current is UpdateState.Downloading
    val ready = current is UpdateState.Ready
    var collapsed by rememberSaveable(version, downloading, ready) { mutableStateOf(false) }
    var hidden by rememberSaveable(version, downloading, ready) { mutableStateOf(false) }
    if (hidden) return
    val label = when (current) {
        is UpdateState.Downloading -> if (current.received >= current.offer.size) t("校验中","Verifying") else
            "${(100.0 * current.received / current.offer.size.coerceAtLeast(1)).toInt().coerceIn(0, 99)}%"
        is UpdateState.Installing -> t("正在安装", "Installing")
        is UpdateState.Ready -> t("可以安装", "Ready")
        is UpdateState.Available -> if (current.partial > 0) t("已暂停","Paused") else t("下载失败","Download failed")
    }
    Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp)
        .padding(bottom = if (bottom > 0.dp) bottom + 10.dp else 12.dp)
        .then(if (bottom > 0.dp) Modifier else Modifier.navigationBarsPadding())
        .widthIn(max = 480.dp).fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        if (collapsed) {
            PillAction({ collapsed = false }, Modifier.testTag("update-expand"), primary = true) {
                GlyphIcon(Glyph.Update)
                Spacer(Modifier.width(8.dp))
                ScriptText(label)
            }
        } else {
            Surface(shape = RoundedCornerShape(24.dp), elevation = 6.dp, modifier = Modifier.fillMaxWidth()
                .testTag("update-window")) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ScriptText("Semplice v$version", Modifier.weight(1f).clickable(onClick = openDetails),
                            style = MaterialTheme.typography.subtitle1)
                        GlyphButton(Glyph.Down, t("收起","Minimize"), { collapsed = true }, Modifier.testTag("update-minimize"))
                        if (!downloading) GlyphButton(Glyph.Close, t("关闭","Close"), { hidden = true })
                    }
                    when (current) {
                        is UpdateState.Downloading -> DownloadProgress(current, Modifier.testTag("update-window-progress"))
                        is UpdateState.Ready -> if (current.issue == null) ScriptText(stringResource(R.string.update_ready))
                            else UpdateProblem(current.issue)
                        is UpdateState.Installing -> ScriptText(stringResource(R.string.update_installing))
                        is UpdateState.Available -> {
                            if (current.partial > 0) DownloadProgress(UpdateState.Downloading(current.offer, current.partial), paused = true)
                            UpdateProblem(current.issue)
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SmallAction(openDetails, Modifier.testTag("update-window-details")) { ScriptText(t("查看详情","Details")) }
                        when (current) {
                            is UpdateState.Downloading -> {
                                GlyphButton(Glyph.Pause, t("暂停下载", "Pause download"), updates::pauseDownload,
                                    Modifier.testTag("update-window-pause"), enabled = current.received in 1 until current.offer.size)
                                PillAction(updates::cancelDownload, Modifier.testTag("update-window-cancel")) {
                                    ScriptText(t("取消下载","Cancel download"))
                                }
                            }
                            is UpdateState.Ready -> PillAction(LocalUpdateInstall.current, Modifier.testTag("update-window-install"), primary = true) {
                                ScriptText(stringResource(R.string.update_install))
                            }
                            is UpdateState.Available -> PillAction(updates::download, Modifier.testTag("update-window-retry")) {
                                ScriptText(if (current.partial > 0) t("继续下载","Resume") else t("重新下载","Retry"))
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}
