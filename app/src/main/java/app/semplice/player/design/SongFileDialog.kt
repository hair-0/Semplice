package app.semplice.player.design

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.FolderLocation
import app.semplice.player.library.MusicFolder
import app.semplice.player.library.SourceProblem
import app.semplice.player.library.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun SongFileDialog(model: MainViewModel, track: Track, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var confirm by rememberSaveable(track.id) { mutableStateOf(false) }
    var retry by rememberSaveable(track.id) { mutableStateOf(false) }
    var busy by remember(track.id) { mutableStateOf(false) }
    var browse by remember(track.id) { mutableStateOf<Boolean?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) model.finishFileDeletion(track, retry)
        dismiss()
    }
    if (browse != null) {
        BrowseLocation(model, songId = track.id, manual = browse == false, onClose = dismiss)
    } else if (confirm) {
        GlassAlert(onDismissRequest = { if (!busy) dismiss() },
            title = { ScriptText(stringResource(R.string.delete_audio)) },
            text = { ScriptText(stringResource(R.string.delete_audio_body, track.title)) },
            confirmButton = {
                PillAction(enabled = !busy, onClick = {
                    if (busy) return@PillAction
                    busy = true
                    scope.launch {
                        try {
                            val grant = model.songFiles.delete(track)
                            if (grant == null) dismiss()
                            else {
                                retry = grant.retry
                                consent.launch(IntentSenderRequest.Builder(grant.request.intentSender).build())
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { model.showMessage(R.string.delete_denied); dismiss() }
                    }
                }) { ScriptText(stringResource(R.string.delete_audio), color = MaterialTheme.colors.error) }
            },
            dismissButton = { TextButton(dismiss, enabled = !busy) { ScriptText(stringResource(R.string.cancel)) } })
    } else GlassAlert(dismiss, title = { ScriptText(track.title, maxLines = 2) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillAction({ browse = true }, Modifier.fillMaxWidth()) { ScriptText(stringResource(R.string.open_folder)) }
            TextButton({ browse = false }, Modifier.fillMaxWidth()) { ScriptText(stringResource(R.string.files_more_locations)) }
            PillAction({ model.hideTrack(track); dismiss() }, Modifier.fillMaxWidth()) {
                ScriptText(stringResource(R.string.hide_track))
            }
            ScriptText(stringResource(R.string.files_hide_hint), color = supportingColor(), style = MaterialTheme.typography.caption)
            PillAction({ confirm = true }, Modifier.fillMaxWidth()) {
                ScriptText(stringResource(R.string.delete_audio), color = MaterialTheme.colors.error)
            }
        }
    }, confirmButton = { TextButton(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}

internal val SourceProblem.message: Int get() = when (this) {
    SourceProblem.MISSING -> R.string.files_missing
    SourceProblem.ACCESS -> R.string.files_access_lost
    SourceProblem.NO_DIRECTORY -> R.string.files_no_parent
    SourceProblem.NO_MANAGER -> R.string.files_unavailable
    SourceProblem.EXCLUDED -> R.string.files_excluded
    SourceProblem.UNAVAILABLE -> R.string.files_read_failed
}

@Composable
internal fun rememberAudioRegrant(model: MainViewModel, done: () -> Unit = {}): (String, Uri?) -> Unit {
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = expected
        expected = null
        if (id != null && result.resultCode == Activity.RESULT_OK) result.data?.data?.let {
            model.renewFileAccess(id, it)
            done()
        }
    }
    return { id, initial ->
        expected = id
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "application/ogg"))
        if (initial != null) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
        runCatching { launcher.launch(intent) }.onFailure { expected = null; model.showMessage(R.string.files_unavailable) }
    }
}

private fun Context.tryActivity(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: android.content.ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalArgumentException) {
    false
}

@Composable
internal fun BrowseLocation(model: MainViewModel, songId: String? = null, folder: MusicFolder? = null,
    manual: Boolean = false, reauthorizeFolder: (() -> Unit)? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val renew = rememberAudioRegrant(model, onClose)
    var fallback by remember(songId, folder) { mutableStateOf<FolderLocation?>(null) }
    LaunchedEffect(songId, folder, manual) {
        val target = try {
            if (songId != null) model.songFiles.folder(songId) else model.songFiles.folderRoot(requireNotNull(folder))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { FolderLocation(null, "", SourceProblem.UNAVAILABLE) }
        // Launch directly. Package visibility can make resolveActivity() return a false negative.
        if (manual) fallback = target
        else if (target.problem == null && target.viewIntents().any { context.tryActivity(it) }) onClose()
        else fallback = target.copy(problem = target.problem ?: SourceProblem.NO_MANAGER)
    }
    val target = fallback
    GlassAlert(onClose, title = { ScriptText(stringResource(R.string.open_folder)) }, text = {
        if (target == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            target.problem?.let { ScriptText(stringResource(it.message)) }
            if (target.path.isNotBlank()) SelectionContainer {
                ScriptText(target.path, style = MaterialTheme.typography.body2, color = supportingColor())
            }
            if (target.initial != null) PillAction({
                if (context.tryActivity(target.pickerIntent())) onClose() else model.showMessage(R.string.files_unavailable)
            }) { ScriptText(stringResource(R.string.files_system_picker)) }
            if (target.path.isNotBlank()) PillAction({
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Semplice", target.path))
                model.showMessage(R.string.files_copied)
            }) { ScriptText(stringResource(R.string.files_copy_position)) }
            if (songId != null) PillAction({ renew(songId, target.initial) }) {
                ScriptText(stringResource(R.string.files_regrant_audio))
            }
            if (reauthorizeFolder != null) PillAction({ onClose(); reauthorizeFolder() }) {
                ScriptText(stringResource(R.string.folder_reauthorize))
            }
        }
    }, confirmButton = { TextButton(onClose) { ScriptText(stringResource(R.string.cancel)) } })
}
