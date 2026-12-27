package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import app.semplice.player.BuildConfig
import app.semplice.player.R
import app.semplice.player.updates.AppUpdateCoordinator
import app.semplice.player.updates.RELEASES_PAGE
import app.semplice.player.updates.releaseNotes
import app.semplice.player.updates.UpdateIssue
import app.semplice.player.updates.UpdateState

internal val LocalUpdateInstall = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun rememberUpdateInstaller(updates: AppUpdateCoordinator): () -> Unit {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val confirmation by updates.confirmation.collectAsStateWithLifecycle()
    val permissionSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updates.permissionSettingsClosed()
    }
    LaunchedEffect(confirmation, lifecycle) {
        val request = confirmation ?: return@LaunchedEffect
        // An installer callback must not start an Activity from a background receiver.
        lifecycle.withResumed {
            updates.takeConfirmation(request.sessionId)?.let { intent ->
                runCatching { context.startActivity(intent) }
                    .onFailure { updates.confirmationUnavailable(request.sessionId) }
            }
        }
    }

    return {
        if (updates.install()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
            runCatching { permissionSettings.launch(intent) }.onFailure { updates.permissionSettingsUnavailable() }
        }
    }
}

@Composable
internal fun UpdateScene(updates: AppUpdateCoordinator, bottom: Dp) {
    val state by updates.state.collectAsStateWithLifecycle()
    val t = labels()
    TrackedColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = bottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("settings-UPDATE"),
    ) {
        item {
            Text(stringResource(R.string.update_installed, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.subtitle1)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val current = state) {
                    UpdateState.Loading, UpdateState.Checking -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(if (current == UpdateState.Checking) R.string.update_checking else R.string.update_loading))
                    }
                    UpdateState.Idle, UpdateState.Current, UpdateState.NoRelease, is UpdateState.Failed -> {
                        if (current is UpdateState.Failed) UpdateProblem(current.issue)
                        else Text(
                            stringResource(when (current) {
                                UpdateState.Current -> R.string.update_current
                                UpdateState.NoRelease -> R.string.update_no_release
                                else -> R.string.update_intro
                            }),
                            modifier = Modifier.testTag("update-check-status"),
                        )
                        PillAction(updates::check, Modifier.testTag("update-check")) {
                            Text(stringResource(R.string.update_check))
                        }
                    }
                    is UpdateState.Available -> {
                        UpdatePackage(current.offer.version.toString(), current.offer.size)
                        UpdateProblem(current.issue)
                        if (current.partial > 0) {
                            DownloadProgress(UpdateState.Downloading(current.offer, current.partial), paused = true)
                            SmallAction(updates::cancelDownload) { Text(t("清除下载", "Discard download")) }
                        }
                        PillAction(updates::download, Modifier.testTag("update-download")) {
                            Text(if (current.partial > 0) t("继续下载", "Resume") else stringResource(R.string.update_download))
                        }
                        SmallAction(updates::check, Modifier.testTag("update-check")) {
                            Text(stringResource(R.string.update_check))
                        }
                    }
                    is UpdateState.Downloading -> {
                        UpdatePackage(current.offer.version.toString(), current.offer.size)
                        DownloadProgress(current, Modifier.testTag("update-progress"))
                        PillAction(updates::pauseDownload, enabled = current.received in 1 until current.offer.size) {
                            Text(t("暂停下载", "Pause"))
                        }
                        SmallAction(updates::cancelDownload, Modifier.testTag("update-cancel-download")) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                    is UpdateState.Ready -> {
                        PillAction(updates::check, enabled = current.update.sessionId == null) { Text(stringResource(R.string.update_check)) }
                        UpdatePackage(current.update.versionName, current.update.size)
                        Text(stringResource(R.string.update_ready), Modifier.testTag("update-ready-message"))
                        UpdateProblem(current.issue)
                        PillAction(LocalUpdateInstall.current, Modifier.testTag("update-install"), primary = true) {
                            Text(stringResource(R.string.update_install))
                        }
                        SmallAction(updates::discardDownload, Modifier.testTag("update-discard")) {
                            Text(stringResource(R.string.update_discard))
                        }
                    }
                    is UpdateState.Installing -> {
                        UpdatePackage(current.update.versionName, current.update.size)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_installing), Modifier.testTag("update-installing"))
                    }
                }
            }
        }
        val notes = state.releaseNotes
        if (notes.isNotBlank()) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.subtitle1)
                Text(notes, style = MaterialTheme.typography.body2)
            }
        }
        item {
            val links = LocalUriHandler.current
            val context = LocalContext.current
            SmallAction({
                runCatching { links.openUri(RELEASES_PAGE) }.onFailure {
                    android.widget.Toast.makeText(context, R.string.action_failed, android.widget.Toast.LENGTH_SHORT).show()
                }
            }, Modifier.testTag("update-releases-page")) {
                Text(t("在 GitHub 查看所有版本", "View releases on GitHub"))
            }
        }
    }
}

@Composable
internal fun UpdatePackage(version: String, size: Long) {
    Text(stringResource(R.string.update_candidate, version), style = MaterialTheme.typography.h6)
    Text(stringResource(R.string.update_size, Formatter.formatFileSize(LocalContext.current, size)),
        style = MaterialTheme.typography.body2, color = supportingColor())
}

@Composable
internal fun UpdateProblem(issue: UpdateIssue?) {
    if (issue == null) return
    Text(
        stringResource(when (issue) {
            UpdateIssue.NETWORK -> R.string.update_error_network
            UpdateIssue.RATE_LIMITED -> R.string.update_error_rate
            UpdateIssue.INCOMPATIBLE -> R.string.update_incompatible
            UpdateIssue.BAD_RELEASE -> R.string.update_error_release
            UpdateIssue.STORAGE -> R.string.update_error_storage
            UpdateIssue.BAD_APK -> R.string.update_error_apk
            UpdateIssue.DOWNLOAD_CANCELED -> R.string.update_download_canceled
            UpdateIssue.INSTALL_PERMISSION -> R.string.update_install_permission
            UpdateIssue.INSTALL_BLOCKED -> R.string.update_install_blocked
            UpdateIssue.INSTALL_FAILED -> R.string.update_install_failed
            UpdateIssue.INSTALL_CANCELED -> R.string.update_install_canceled
        }),
        modifier = Modifier.testTag("update-issue"),
        style = MaterialTheme.typography.body2,
    )
}
