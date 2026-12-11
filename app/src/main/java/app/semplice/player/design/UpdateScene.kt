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
import androidx.compose.material.OutlinedButton
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.semplice.player.updates.UpdateIssue
import app.semplice.player.updates.UpdateState

@Composable
internal fun UpdateScene(updates: AppUpdateCoordinator, bottom: Dp) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by updates.state.collectAsStateWithLifecycle()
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
                        OutlinedButton(updates::check, Modifier.testTag("update-check")) {
                            Text(stringResource(R.string.update_check))
                        }
                    }
                    is UpdateState.Available -> {
                        UpdatePackage(current.offer.version.toString(), current.offer.size)
                        UpdateProblem(current.issue)
                        OutlinedButton(updates::download, Modifier.testTag("update-download")) {
                            Text(stringResource(R.string.update_download))
                        }
                        TextButton(updates::check, Modifier.testTag("update-check")) {
                            Text(stringResource(R.string.update_check))
                        }
                    }
                    is UpdateState.Downloading -> {
                        UpdatePackage(current.offer.version.toString(), current.offer.size)
                        LinearProgressIndicator(
                            progress = (current.received.toDouble() / current.offer.size).toFloat().coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth().testTag("update-progress"),
                        )
                        Text(
                            stringResource(R.string.update_downloading,
                                Formatter.formatFileSize(context, current.received), Formatter.formatFileSize(context, current.offer.size)),
                            style = MaterialTheme.typography.body2,
                        )
                        TextButton(updates::cancelDownload, Modifier.testTag("update-cancel-download")) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                    is UpdateState.Ready -> {
                        PillAction(updates::check, enabled = current.update.sessionId == null) { Text(stringResource(R.string.update_check)) }
                        UpdatePackage(current.update.versionName, current.update.size)
                        Text(stringResource(R.string.update_ready), Modifier.testTag("update-ready-message"))
                        UpdateProblem(current.issue)
                        OutlinedButton(
                            onClick = {
                                if (updates.install()) {
                                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
                                    runCatching { permissionSettings.launch(intent) }
                                        .onFailure { updates.permissionSettingsUnavailable() }
                                }
                            },
                            modifier = Modifier.testTag("update-install"),
                        ) { Text(stringResource(R.string.update_install)) }
                        TextButton(updates::discardDownload, Modifier.testTag("update-discard")) {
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
        val notes = (state as? UpdateState.Available)?.offer?.notes
        if (!notes.isNullOrBlank()) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.subtitle1)
                Text(notes, style = MaterialTheme.typography.body2)
            }
        }
    }
}

@Composable
private fun UpdatePackage(version: String, size: Long) {
    Text(stringResource(R.string.update_candidate, version), style = MaterialTheme.typography.h6)
    Text(stringResource(R.string.update_size, Formatter.formatFileSize(LocalContext.current, size)),
        style = MaterialTheme.typography.body2, color = supportingColor())
}

@Composable
private fun UpdateProblem(issue: UpdateIssue?) {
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
